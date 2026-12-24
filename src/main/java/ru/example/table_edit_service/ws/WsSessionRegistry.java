package ru.example.table_edit_service.ws;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import ru.example.table_edit_service.config.AppProperties;
import ru.example.table_edit_service.config.JwtActor;
import tools.jackson.databind.ObjectMapper;

/** Хранит WebSocket-сессии и подписки на таблицы. */
@Component
public class WsSessionRegistry {
    private static final Logger log = LoggerFactory.getLogger(WsSessionRegistry.class);
    private final ConcurrentMap<String, Client> sessions = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, ConcurrentMap<String, Client>> tables = new ConcurrentHashMap<>();
    private final AppProperties.Ws properties;
    private final ObjectMapper json;
    private final ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
    private final Object lifecycleLock = new Object();
    private volatile boolean shuttingDown;

    public WsSessionRegistry(AppProperties properties, ObjectMapper json) {
        this.properties = properties.ws();
        this.json = json;
        if (this.properties.maxPendingMessages() < 1) {
            throw new IllegalArgumentException("app.ws.max-pending-messages должен быть положительным");
        }
    }

    void register(WebSocketSession session, String actor, Instant expiresAt) {
        var decorated = new ConcurrentWebSocketSessionDecorator(session, properties.sendTimeLimitMs(),
                properties.sendBufferBytes());
        synchronized (lifecycleLock) {
            if (!shuttingDown) {
                sessions.put(session.getId(), new Client(decorated, actor, expiresAt));
                return;
            }
        }
        close(decorated, CloseStatus.GOING_AWAY);
    }

    String actor(String sessionId) {
        Client client = sessions.get(sessionId);
        if (client == null) {
            return null;
        }
        synchronized (client) {
            return usableLocked(client) ? client.actor : null;
        }
    }

    void closeExpired(String sessionId) {
        Client client = sessions.get(sessionId);
        if (client != null) {
            synchronized (client) {
                usableLocked(client);
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.ws.expired-session-sweep-ms:30000}")
    void sweepExpiredSessions() {
        for (Client client : sessions.values().toArray(Client[]::new)) {
            synchronized (client) {
                usableLocked(client);
            }
        }
    }

    /** Регистрирует подписку клиента на таблицу. */
    void subscribe(String sessionId, UUID tableId, Supplier<Long> sendSnapshot) {
        Client client = sessions.get(sessionId);
        if (client == null) {
            return;
        }
        Subscription subscription;
        synchronized (client) {
            if (!usableLocked(client) || client.subscription != null) {
                return;
            }
            subscription = new Subscription(tableId, client.snapshotVersions.put(tableId, -1L));
            client.subscription = subscription;
            tables.compute(tableId, (id, subscribers) -> {
                var target = subscribers == null ? new ConcurrentHashMap<String, Client>() : subscribers;
                target.put(sessionId, client);
                return target;
            });
        }
        long version;
        try {
            version = sendSnapshot.get();
        } catch (RuntimeException e) {
            synchronized (client) {
                finishSubscriptionLocked(client, subscription, null);
            }
            throw e;
        }
        synchronized (client) {
            finishSubscriptionLocked(client, subscription, version);
        }
    }

    private void finishSubscriptionLocked(Client client, Subscription subscription, Long version) {
        if (!usableLocked(client) || client.subscription != subscription) {
            return;
        }
        client.subscription = null;
        client.pendingCount -= subscription.responses.size() + subscription.updates.size();
        Long boundary = version == null ? subscription.previousVersion : version;
        if (boundary == null) {
            removeSubscriptionLocked(client, subscription.tableId);
            return;
        }
        client.snapshotVersions.put(subscription.tableId, boundary);
        if (version != null) {
            client.pending.addAll(subscription.responses);
            client.pendingCount += subscription.responses.size();
        }
        for (var update : subscription.updates) {
            if (update.version() > boundary) {
                client.pending.addLast(update.message());
                client.pendingCount++;
            }
        }
        startDrainLocked(client);
    }

    void unsubscribe(String sessionId, UUID tableId) {
        Client client = sessions.get(sessionId);
        if (client != null) {
            synchronized (client) {
                var subscription = client.subscription;
                if (subscription != null && subscription.tableId.equals(tableId)) {
                    client.pendingCount -= subscription.responses.size() + subscription.updates.size();
                    client.subscription = null;
                }
                removeSubscriptionLocked(client, tableId);
            }
        }
    }

    void remove(String sessionId) {
        Client client = sessions.get(sessionId);
        if (client != null) {
            synchronized (client) {
                terminateLocked(client, null);
            }
        }
    }

    void send(String sessionId, Object message) {
        sendFrame(sessionId, new TextMessage(json.writeValueAsString(message)));
    }

    void sendFrame(String sessionId, TextMessage payload) {
        Client client = sessions.get(sessionId);
        if (client == null) {
            return;
        }
        synchronized (client) {
            if (!usableLocked(client) || !reserveLocked(client)) {
                return;
            }
            var subscription = client.subscription;
            if (subscription != null && subscription.owner == Thread.currentThread()) {
                subscription.responses.addLast(payload);
            } else {
                client.pending.addLast(payload);
                startDrainLocked(client);
            }
        }
    }

    void broadcast(UUID tableId, long version, Object message) {
        var subscribers = tables.get(tableId);
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        var payload = new TextMessage(json.writeValueAsString(message));
        for (Client client : subscribers.values()) {
            synchronized (client) {
                if (!usableLocked(client)) {
                    continue;
                }
                Long snapshotVersion = client.snapshotVersions.get(tableId);
                if (snapshotVersion == null || version <= snapshotVersion || !reserveLocked(client)) {
                    continue;
                }
                var subscription = client.subscription;
                if (subscription != null && subscription.tableId.equals(tableId)) {
                    subscription.updates.addLast(new PendingUpdate(version, payload));
                } else {
                    client.pending.addLast(payload);
                    startDrainLocked(client);
                }
            }
        }
    }

    private boolean reserveLocked(Client client) {
        if (client.pendingCount >= properties.maxPendingMessages()) {
            terminateLocked(client, CloseStatus.SESSION_NOT_RELIABLE);
            return false;
        }
        client.pendingCount++;
        return true;
    }

    private boolean usableLocked(Client client) {
        if (!client.closed) {
            if (shuttingDown) {
                terminateLocked(client, CloseStatus.GOING_AWAY);
            } else if (JwtActor.expired(client.expiresAt)) {
                terminateLocked(client, CloseStatus.POLICY_VIOLATION);
            }
        }
        return !client.closed;
    }

    private void startDrainLocked(Client client) {
        if (client.closed || client.draining || client.pending.isEmpty()) {
            return;
        }
        client.draining = true;
        try {
            senders.execute(() -> drain(client));
        } catch (RejectedExecutionException e) {
            terminateLocked(client, CloseStatus.GOING_AWAY);
        }
    }

    private void drain(Client client) {
        try {
            while (true) {
                TextMessage message;
                synchronized (client) {
                    if (!usableLocked(client)) {
                        return;
                    }
                    message = client.pending.pollFirst();
                    if (message == null) {
                        client.draining = false;
                        return;
                    }
                    client.pendingCount--;
                }
                if (JwtActor.expired(client.expiresAt)) {
                    synchronized (client) {
                        terminateLocked(client, CloseStatus.POLICY_VIOLATION);
                    }
                    return;
                }
                if (!client.session.isOpen()) {
                    synchronized (client) {
                        terminateLocked(client, null);
                    }
                    return;
                }
                client.session.sendMessage(message);
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Ошибка отправки в WS-сессию {}", client.session.getId(), e);
            synchronized (client) {
                terminateLocked(client, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }

    private void removeSubscriptionLocked(Client client, UUID tableId) {
        client.snapshotVersions.remove(tableId);
        tables.computeIfPresent(tableId, (id, subscribers) -> {
            subscribers.remove(client.session.getId(), client);
            return subscribers.isEmpty() ? null : subscribers;
        });
    }

    private void terminateLocked(Client client, CloseStatus status) {
        if (client.closed) {
            return;
        }
        client.closed = true;
        client.draining = false;
        client.pending.clear();
        if (client.subscription != null) {
            client.subscription.responses.clear();
            client.subscription.updates.clear();
            client.subscription = null;
        }
        client.pendingCount = 0;
        sessions.remove(client.session.getId(), client);
        for (UUID tableId : Set.copyOf(client.snapshotVersions.keySet())) {
            removeSubscriptionLocked(client, tableId);
        }
        if (status != null) {
            Thread.startVirtualThread(() -> close(client.session, status));
        }
    }

    private static void close(ConcurrentWebSocketSessionDecorator session, CloseStatus status) {
        try {
            if (status.equals(CloseStatus.POLICY_VIOLATION)) {
                session.getDelegate().close(status);
            } else {
                session.close(status);
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Не удалось закрыть WS-сессию {}", session.getId(), e);
        }
    }

    @PreDestroy
    void shutdown() {
        Client[] clients;
        synchronized (lifecycleLock) {
            shuttingDown = true;
            clients = sessions.values().toArray(Client[]::new);
        }
        for (Client client : clients) {
            synchronized (client) {
                terminateLocked(client, CloseStatus.GOING_AWAY);
            }
        }
        senders.shutdownNow();
        try {
            if (!senders.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("WS-отправители не завершились за отведённое время");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class Client {
        private final ConcurrentWebSocketSessionDecorator session;
        private final String actor;
        private final Instant expiresAt;
        private final Map<UUID, Long> snapshotVersions = new HashMap<>();
        private final ArrayDeque<TextMessage> pending = new ArrayDeque<>();
        private Subscription subscription;
        private int pendingCount;
        private boolean draining;
        private boolean closed;

        private Client(ConcurrentWebSocketSessionDecorator session, String actor, Instant expiresAt) {
            this.session = session;
            this.actor = actor;
            this.expiresAt = expiresAt;
        }
    }

    /** Состояние подписки на время чтения снапшота. */
    private static final class Subscription {
        private final Thread owner = Thread.currentThread();
        private final UUID tableId;
        private final Long previousVersion;
        private final ArrayDeque<TextMessage> responses = new ArrayDeque<>();
        private final ArrayDeque<PendingUpdate> updates = new ArrayDeque<>();

        private Subscription(UUID tableId, Long previousVersion) {
            this.tableId = tableId;
            this.previousVersion = previousVersion;
        }
    }

    private record PendingUpdate(long version, TextMessage message) {}
}
