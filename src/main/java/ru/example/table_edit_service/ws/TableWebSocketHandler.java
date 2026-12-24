package ru.example.table_edit_service.ws;

import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import ru.example.table_edit_service.config.AppProperties;
import ru.example.table_edit_service.config.JwtActor;
import ru.example.table_edit_service.event.TableEventBus;
import ru.example.table_edit_service.model.EditCommand;
import ru.example.table_edit_service.model.EditResult;
import ru.example.table_edit_service.service.TableEditService;
import ru.example.table_edit_service.service.TableNotFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

/** Обрабатывает WebSocket-протокол таблицы. */
@Component
public class TableWebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(TableWebSocketHandler.class);

    private final WsSessionRegistry sessions;
    private final TableEditService edits;
    private final ObjectMapper objectMapper;
    private final ObjectReader json;
    private final AppProperties properties;
    private final TableEventBus bus;

    public TableWebSocketHandler(WsSessionRegistry sessions, TableEditService edits, ObjectMapper json,
                                 AppProperties properties, TableEventBus bus) {
        this.sessions = sessions;
        this.edits = edits;
        this.objectMapper = json;
        this.json = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.properties = properties;
        this.bus = bus;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        String actor = JwtActor.resolve(session.getPrincipal());
        var expiresAt = JwtActor.expiresAt(session.getPrincipal());
        if (!JwtActor.valid(actor) || JwtActor.expired(expiresAt)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        session.setTextMessageSizeLimit(properties.ws().maxTextMessageBytes());
        sessions.register(session, actor, expiresAt);
        sessions.send(session.getId(), new WsMessages.Hello("hello", session.getId(), bus.nodeId(), actor));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String sessionId = session.getId();
        if (JwtActor.expired(JwtActor.expiresAt(session.getPrincipal()))) {
            sessions.closeExpired(sessionId);
            return;
        }
        String actor = sessions.actor(sessionId);
        if (actor == null) {
            return;
        }
        try {
            JsonNode request = json.readTree(message.getPayload());
            if (request == null || !request.isObject()) {
                throw new IllegalArgumentException("Ожидается JSON-объект");
            }
            switch (text(request, "type")) {
                case "subscribe" -> subscribe(sessionId, request);
                case "unsubscribe" -> sessions.unsubscribe(sessionId, uuid(request, "tableId"));
                case "edit" -> edit(sessionId, actor, request);
                case "ping" -> sessions.send(sessionId, new WsMessages.Pong("pong"));
                default -> error(sessionId, "INVALID_REQUEST", "Неизвестный тип сообщения");
            }
        } catch (SnapshotTooLargeException e) {
            error(sessionId, "SNAPSHOT_TOO_LARGE", "Снапшот превышает лимит размера WebSocket-сообщения");
        } catch (TableNotFoundException e) {
            error(sessionId, "TABLE_NOT_FOUND", e.getMessage());
        } catch (JacksonException | IllegalArgumentException e) {
            error(sessionId, "INVALID_REQUEST", "Некорректное сообщение");
        } catch (RuntimeException e) {
            log.error("Ошибка обработки WS-сообщения сессии {}", sessionId, e);
            error(sessionId, "INTERNAL_ERROR", "Не удалось обработать сообщение");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws IOException {
        sessions.remove(session.getId());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    private void subscribe(String sessionId, JsonNode request) {
        UUID tableId = uuid(request, "tableId");
        boolean hasVersion = request.has("lastKnownVersion");
        long fromVersion = hasVersion ? number(request, "lastKnownVersion") : 0;
        if (fromVersion < 0) {
            throw new IllegalArgumentException("lastKnownVersion должен быть неотрицательным");
        }
        sessions.subscribe(sessionId, tableId, () -> {
            if (hasVersion && fromVersion == edits.currentVersion(tableId)) {
                sessions.send(sessionId, new WsMessages.Subscribed("subscribed", tableId, fromVersion, fromVersion, 0));
                return fromVersion;
            }
            var snapshot = edits.snapshot(tableId, fromVersion, properties.events().replayLimit());
            long version = snapshot.version();
            byte[] snapshotPayload = null;
            if (!hasVersion || fromVersion != version) {
                snapshotPayload = objectMapper.writeValueAsBytes(new WsMessages.Snapshot(snapshot));
                if (snapshotPayload.length > properties.ws().maxSnapshotBytes()) {
                    throw new SnapshotTooLargeException();
                }
            }
            sessions.send(sessionId, new WsMessages.Subscribed("subscribed", tableId, fromVersion, version,
                    snapshot.events().size()));
            if (fromVersion > version) {
                error(sessionId, "CLIENT_AHEAD", "Версия клиента выше версии таблицы");
            }
            if (snapshotPayload != null) {
                sessions.sendFrame(sessionId, new TextMessage(snapshotPayload));
            }
            return version;
        });
    }

    private void edit(String sessionId, String actor, JsonNode request) {
        String editId = text(request, "editId");
        JsonNode value = request.get("value");
        if (value == null || !(value.isString() || value.isNull())) {
            throw new IllegalArgumentException("Значение должно быть строкой или null");
        }
        EditCommand command = new EditCommand(editId, uuid(request, "tableId"), uuid(request, "rowId"),
                text(request, "column"), value.isNull() ? null : value.stringValue(),
                number(request, "baseVersion"), number(request, "clientTs"), actor);
        EditResult result = edits.apply(command);
        switch (result.status()) {
            case APPLIED -> sessions.send(sessionId, new WsMessages.Result("result", editId, true,
                    result.version(), result.cell()));
            case CONFLICT -> sessions.send(sessionId, new WsMessages.Conflict("conflict", editId,
                    result.version(), result.cell(), result.reason(), command.baseVersion()));
            case REJECTED -> error(sessionId, result.reason().name(), switch (result.reason()) {
                case CELL_NOT_FOUND -> "Ячейка не найдена в таблице";
                case UNKNOWN_COLUMN -> "Неизвестный столбец";
                case FUTURE_BASE_VERSION -> "Базовая версия выше версии таблицы";
                default -> "Правка отклонена";
            });
        }
    }

    private void error(String sessionId, String code, String message) {
        sessions.send(sessionId, new WsMessages.Error("error", code, message));
    }

    private static String text(JsonNode request, String key) {
        JsonNode value = request.get(key);
        if (value == null || !value.isString() || value.stringValue().isBlank()) {
            throw new IllegalArgumentException("Ожидается строка: " + key);
        }
        return value.stringValue();
    }

    private static UUID uuid(JsonNode request, String key) {
        String value = text(request, key);
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Ожидается UUID: " + key);
        }
        return id;
    }

    private static long number(JsonNode request, String key) {
        JsonNode value = request.get(key);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException("Ожидается целое число: " + key);
        }
        return value.longValue();
    }

    private static final class SnapshotTooLargeException extends RuntimeException {}
}
