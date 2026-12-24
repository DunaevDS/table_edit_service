package ru.example.table_edit_service.support;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Клиент WebSocket для тестов: буфер входящих сообщений и ожидание по предикату. */
public final class WsTestClient implements AutoCloseable {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    private final ObjectMapper json;
    private final List<JsonNode> inbox = new ArrayList<>();
    private WebSocketSession session;

    private WsTestClient(ObjectMapper json) {
        this.json = json;
    }

    /** Подключается к WebSocket по URL. */
    public static WsTestClient connect(ObjectMapper json, String url) {
        WsTestClient client = new WsTestClient(json);
        client.open(url);
        return client;
    }

    private void open(String url) {
        var handler = new AbstractWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession webSocketSession, TextMessage message) {
                JsonNode node = json.readTree(message.getPayload());
                synchronized (inbox) {
                    inbox.add(node);
                    inbox.notifyAll();
                }
            }
        };
        try {
            session = new StandardWebSocketClient()
                    .execute(handler, url)
                    .get(DEFAULT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось подключиться к " + url + ": " + e, e);
        }
    }

    /** Отправляет объект как JSON. */
    public void send(Object message) {
        send(json.writeValueAsString(message));
    }

    /** Отправляет сырой JSON. */
    public void send(String rawJson) {
        try {
            session.sendMessage(new TextMessage(rawJson));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Не удалось отправить сообщение: " + rawJson, e);
        }
    }

    /** Ждёт первое сообщение, подходящее под предикат. */
    public JsonNode awaitMessage(Predicate<JsonNode> predicate, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (inbox) {
            while (true) {
                JsonNode found = firstMatch(predicate);
                if (found != null) {
                    return found;
                }
                if (!waitUntil(deadline)) {
                    throw new AssertionError("Не дождались сообщения за " + timeout + "; получено: " + inbox);
                }
            }
        }
    }

    public JsonNode awaitMessage(Predicate<JsonNode> predicate) {
        return awaitMessage(predicate, DEFAULT_TIMEOUT);
    }

    /** Проверяет отсутствие подходящих сообщений в течение окна ожидания. */
    public void awaitNoMessage(Predicate<JsonNode> predicate, Duration window) {
        long deadline = System.nanoTime() + window.toNanos();
        synchronized (inbox) {
            while (true) {
                JsonNode found = firstMatch(predicate);
                if (found != null) {
                    throw new AssertionError("Не ожидали сообщения, но получили: " + found);
                }
                if (!waitUntil(deadline)) {
                    return;
                }
            }
        }
    }

    public void awaitNoMessage(Predicate<JsonNode> predicate) {
        awaitNoMessage(predicate, Duration.ofMillis(500));
    }

    /** Возвращает полученные сообщения, подходящие под предикат. */
    public List<JsonNode> messagesMatching(Predicate<JsonNode> predicate) {
        synchronized (inbox) {
            List<JsonNode> result = new ArrayList<>();
            for (JsonNode node : inbox) {
                if (predicate.test(node)) {
                    result.add(node);
                }
            }
            return result;
        }
    }

    public boolean isOpen() {
        return session != null && session.isOpen();
    }

    @Override
    public void close() {
        if (session != null && session.isOpen()) {
            try {
                session.close(CloseStatus.NORMAL);
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    private JsonNode firstMatch(Predicate<JsonNode> predicate) {
        for (JsonNode node : inbox) {
            if (predicate.test(node)) {
                return node;
            }
        }
        return null;
    }

    /** Ждёт уведомления до deadline. */
    private boolean waitUntil(long deadlineNanos) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            return false;
        }
        long millis = remaining / 1_000_000L;
        int nanos = (int) (remaining % 1_000_000L);
        try {
            inbox.wait(millis, nanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ожидание сообщения прервано", e);
        }
        return true;
    }
}
