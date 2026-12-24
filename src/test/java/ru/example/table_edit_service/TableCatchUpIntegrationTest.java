package ru.example.table_edit_service;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.example.table_edit_service.support.JsonSupport.number;
import static ru.example.table_edit_service.support.JsonSupport.text;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import ru.example.table_edit_service.support.TestJwtConfig;
import ru.example.table_edit_service.support.WsTestClient;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwtConfig.class)
class TableCatchUpIntegrationTest extends AbstractIntegrationTest {

    /** Готовит таблицу с одной применённой правкой. */
    private TableRef tableWithOneEdit() {
        TableRef table = createTable();
        WsTestClient bob = connect("bob");
        subscribe(bob, table.tableId());
        Map<String, Object> edit = editMessage(table.tableId(), table.rowId(), "c1", "bob-v1", 0, 1000);
        bob.send(edit);
        JsonNode result = bob.awaitMessage(resultFor(editIdOf(edit)), TIMEOUT);
        assertThat(result.get("applied").booleanValue()).isTrue();
        assertThat(number(result, "version")).isEqualTo(1);
        bob.close();
        return table;
    }

    /** Проверяет получение пропущенных правок при переподключении. */
    @Test
    void reconnectWithMissedVersionReceivesSnapshotWithEvents() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        subscribe(alice, table.tableId());
        alice.close();

        WsTestClient bob = connect("bob");
        subscribe(bob, table.tableId());
        Map<String, Object> edit = editMessage(table.tableId(), table.rowId(), "c1", "bob-v1", 0, 1000);
        bob.send(edit);
        assertThat(bob.awaitMessage(resultFor(editIdOf(edit)), TIMEOUT).get("applied").booleanValue()).isTrue();

        WsTestClient aliceAgain = connect("alice");
        sendSubscribe(aliceAgain, table.tableId(), 0L);

        JsonNode subscribed = aliceAgain.awaitMessage(isType("subscribed"), TIMEOUT);
        assertThat(number(subscribed, "fromVersion")).isZero();
        assertThat(number(subscribed, "version")).isEqualTo(1);
        assertThat(number(subscribed, "missedEvents")).isEqualTo(1);

        JsonNode snapshot = aliceAgain.awaitMessage(isType("snapshot"), TIMEOUT);
        assertThat(number(snapshot, "version")).isEqualTo(1);
        JsonNode cell = findCell(snapshot, table.rowId(), "c1");
        assertThat(text(cell, "value")).isEqualTo("bob-v1");
        assertThat(text(cell, "editActor")).isEqualTo("bob");
        assertThat(number(cell, "editVersion")).isEqualTo(1);

        JsonNode events = snapshot.get("events");
        assertThat(events).isNotNull();
        assertThat(events.size()).isEqualTo(1);
        assertThat(number(events.get(0), "version")).isEqualTo(1);
        assertThat(text(events.get(0), "eventType")).isEqualTo("cell_updated");
        assertThat(text(events.get(0), "actor")).isEqualTo("bob");

        aliceAgain.awaitNoMessage(isType("update"), Duration.ofMillis(400));
    }

    /** Проверяет подключение на актуальной версии без снапшота. */
    @Test
    void reconnectAtCurrentVersionReceivesSubscribedWithoutSnapshot() {
        TableRef table = tableWithOneEdit();

        WsTestClient carol = connect("carol");
        sendSubscribe(carol, table.tableId(), 1L);

        JsonNode subscribed = carol.awaitMessage(isType("subscribed"), TIMEOUT);
        assertThat(number(subscribed, "fromVersion")).isEqualTo(1);
        assertThat(number(subscribed, "version")).isEqualTo(1);
        assertThat(number(subscribed, "missedEvents")).isZero();

        carol.awaitNoMessage(isType("snapshot"), Duration.ofMillis(500));
        carol.awaitNoMessage(isType("error"), Duration.ofMillis(200));
    }

    /** Проверяет обработку lastKnownVersion больше версии сервера. */
    @Test
    void clientAheadReceivesErrorThenSnapshot() {
        TableRef table = tableWithOneEdit();

        WsTestClient dave = connect("dave");
        sendSubscribe(dave, table.tableId(), 7L);

        JsonNode subscribed = dave.awaitMessage(isType("subscribed"), TIMEOUT);
        assertThat(number(subscribed, "fromVersion")).isEqualTo(7);
        assertThat(number(subscribed, "version")).isEqualTo(1);

        JsonNode error = dave.awaitMessage(errorCode("CLIENT_AHEAD"), TIMEOUT);
        assertThat(text(error, "type")).isEqualTo("error");

        JsonNode snapshot = dave.awaitMessage(isType("snapshot"), TIMEOUT);
        assertThat(number(snapshot, "version")).isEqualTo(1);
        assertThat(text(findCell(snapshot, table.rowId(), "c1"), "value")).isEqualTo("bob-v1");
    }
}
