package ru.example.table_edit_service.event;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Шина событий таблиц через Redis. */
public class RedisTableEventBus implements TableEventBus {
    private static final Logger log = LoggerFactory.getLogger(RedisTableEventBus.class);
    private static final ChannelTopic TOPIC = new ChannelTopic("table-edit:events");

    private final String nodeId;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer container;
    private final ObjectMapper json;
    private final EventSubscribers subscribers = new EventSubscribers();
    private final MessageListener redisListener = this::receive;

    public RedisTableEventBus(String nodeId, StringRedisTemplate redis,
                              RedisMessageListenerContainer container, ObjectMapper json) {
        this.nodeId = nodeId;
        this.redis = redis;
        this.container = container;
        this.json = json;
    }

    @PostConstruct
    void start() { container.addMessageListener(redisListener, TOPIC); }

    @PreDestroy
    void stop() { container.removeMessageListener(redisListener, TOPIC); }

    @Override
    public String nodeId() { return nodeId; }

    @Override
    public void publish(TableEvent event) {
        redis.convertAndSend(TOPIC.getTopic(), json.writeValueAsString(new Envelope(nodeId, event)));
    }

    @Override
    public Runnable subscribe(Consumer<TableEvent> listener) { return subscribers.add(listener); }

    private void receive(Message message, byte[] pattern) {
        try {
            Envelope envelope = json.readValue(message.getBody(), Envelope.class);
            if (!valid(envelope)) {
                log.warn("Некорректное событие шины таблиц");
                return;
            }
            subscribers.dispatch(envelope.event());
        } catch (JacksonException e) {
            log.warn("Некорректный JSON события шины таблиц");
        }
    }

    private static boolean valid(Envelope envelope) {
        if (envelope == null || envelope.nodeId() == null || envelope.event() == null) {
            return false;
        }
        TableEvent event = envelope.event();
        var cell = event.cell();
        return envelope.nodeId().equals(event.nodeId()) && event.tableId() != null && event.version() > 0
                && cell != null && cell.editVersion() == event.version() && cell.rowId() != null
                && StringUtils.hasText(cell.column()) && StringUtils.hasText(event.editId());
    }

    private record Envelope(String nodeId, TableEvent event) {}
}
