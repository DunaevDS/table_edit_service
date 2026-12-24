package ru.example.table_edit_service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import ru.example.table_edit_service.support.JsonSupport;
import ru.example.table_edit_service.support.RestTestSupport;
import ru.example.table_edit_service.support.TestJwtConfig;
import ru.example.table_edit_service.support.WsTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Общие помощники интеграционных тестов. */
abstract class AbstractIntegrationTest {
    protected static final Duration TIMEOUT = WsTestClient.DEFAULT_TIMEOUT;

    @LocalServerPort
    protected int port;

    @Autowired
    protected ObjectMapper json;

    protected RestTestSupport rest;

    private final List<WsTestClient> clients = new ArrayList<>();

    @BeforeEach
    void initRest() {
        rest = new RestTestSupport("http://localhost:" + port);
    }

    @AfterEach
    void closeWsClients() {
        clients.forEach(WsTestClient::close);
        clients.clear();
    }

    protected record TableRef(UUID tableId, UUID rowId) {}

    /** Создаёт таблицу через REST. */
    protected TableRef createTable() {
        JsonNode snapshot = rest.createTable(TestJwtConfig.token("owner"), 3, List.of("c1", "c2"));
        UUID tableId = UUID.fromString(JsonSupport.text(snapshot, "tableId"));
        UUID rowId = UUID.fromString(JsonSupport.text(snapshot.get("rows").get(0), "rowId"));
        return new TableRef(tableId, rowId);
    }

    protected String wsUrl(String token) {
        String base = "ws://localhost:" + port + "/ws/tables";
        return token == null ? base : base + "?access_token=" + token;
    }

    protected WsTestClient connect(String actor) {
        return connectWithToken(TestJwtConfig.token(actor));
    }

    protected WsTestClient connectWithToken(String token) {
        WsTestClient client = WsTestClient.connect(json, wsUrl(token));
        clients.add(client);
        return client;
    }

    /** Подписка и ожидание subscribed + snapshot. */
    protected void subscribe(WsTestClient client, UUID tableId) {
        sendSubscribe(client, tableId, null);
        client.awaitMessage(isType("subscribed"), TIMEOUT);
        client.awaitMessage(isType("snapshot"), TIMEOUT);
    }

    /** Отправляет subscribe. */
    protected void sendSubscribe(WsTestClient client, UUID tableId, Long lastKnownVersion) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "subscribe");
        message.put("tableId", tableId.toString());
        if (lastKnownVersion != null) {
            message.put("lastKnownVersion", lastKnownVersion);
        }
        client.send(message);
    }

    protected Map<String, Object> editMessage(UUID tableId, UUID rowId, String column, String value,
                                              long baseVersion, long clientTs) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "edit");
        message.put("editId", UUID.randomUUID().toString());
        message.put("tableId", tableId.toString());
        message.put("rowId", rowId.toString());
        message.put("column", column);
        message.put("value", value);
        message.put("baseVersion", baseVersion);
        message.put("clientTs", clientTs);
        return message;
    }

    protected static String editIdOf(Map<String, Object> message) {
        return (String) message.get("editId");
    }

    protected static Predicate<JsonNode> isType(String type) {
        return JsonSupport.ofType(type);
    }

    protected static Predicate<JsonNode> resultFor(String editId) {
        return message -> isType("result").test(message)
                && editId.equals(JsonSupport.text(message, "editId"));
    }

    protected static Predicate<JsonNode> conflictFor(String editId) {
        return message -> isType("conflict").test(message)
                && editId.equals(JsonSupport.text(message, "editId"));
    }

    protected static Predicate<JsonNode> errorCode(String code) {
        return message -> isType("error").test(message)
                && code.equals(JsonSupport.text(message, "code"));
    }

    protected static Predicate<JsonNode> updateWith(long version, String value) {
        return message -> isType("update").test(message)
                && JsonSupport.number(message, "version") == version
                && value.equals(JsonSupport.text(message.get("cell"), "value"));
    }

    protected static JsonNode findCell(JsonNode snapshot, UUID rowId, String column) {
        for (JsonNode cell : snapshot.get("cells")) {
            if (rowId.toString().equals(JsonSupport.text(cell, "rowId"))
                    && column.equals(JsonSupport.text(cell, "column"))) {
                return cell;
            }
        }
        return null;
    }
}
