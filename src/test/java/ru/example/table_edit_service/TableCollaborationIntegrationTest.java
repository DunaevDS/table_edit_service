package ru.example.table_edit_service;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.example.table_edit_service.support.JsonSupport.number;
import static ru.example.table_edit_service.support.JsonSupport.text;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import ru.example.table_edit_service.support.JsonSupport;
import ru.example.table_edit_service.support.TestJwtConfig;
import ru.example.table_edit_service.support.WsTestClient;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwtConfig.class)
class TableCollaborationIntegrationTest extends AbstractIntegrationTest {

    /** Проверяет применение и рассылку сильной правки, пришедшей второй. */
    @Test
    void winnerArrivingSecondIsAppliedAndBroadcastToAll() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        WsTestClient bob = connect("bob");
        WsTestClient carol = connect("carol");
        subscribe(alice, table.tableId());
        subscribe(bob, table.tableId());
        subscribe(carol, table.tableId());

        Map<String, Object> aliceEdit = editMessage(table.tableId(), table.rowId(), "c1", "alice-v1", 0, 1000);
        alice.send(aliceEdit);
        JsonNode aliceResult = alice.awaitMessage(resultFor(editIdOf(aliceEdit)), TIMEOUT);
        assertThat(aliceResult.get("applied").booleanValue()).isTrue();
        assertThat(number(aliceResult, "version")).isEqualTo(1);
        assertThat(text(aliceResult.get("cell"), "value")).isEqualTo("alice-v1");

        for (WsTestClient client : List.of(alice, bob, carol)) {
            JsonNode update = client.awaitMessage(updateWith(1, "alice-v1"), TIMEOUT);
            assertThat(number(update, "version")).isEqualTo(1);
        }

        Map<String, Object> bobEdit = editMessage(table.tableId(), table.rowId(), "c1", "bob-v2", 0, 2000);
        bob.send(bobEdit);
        JsonNode bobResult = bob.awaitMessage(resultFor(editIdOf(bobEdit)), TIMEOUT);
        assertThat(bobResult.get("applied").booleanValue()).isTrue();
        assertThat(number(bobResult, "version")).isEqualTo(2);
        assertThat(text(bobResult.get("cell"), "value")).isEqualTo("bob-v2");
        assertThat(text(bobResult.get("cell"), "editActor")).isEqualTo("bob");

        for (WsTestClient client : List.of(alice, bob, carol)) {
            JsonNode update = client.awaitMessage(updateWith(2, "bob-v2"), TIMEOUT);
            assertThat(number(update, "version")).isEqualTo(2);
            assertThat(text(update.get("cell"), "editActor")).isEqualTo("bob");
        }

        List<Long> carolVersions = carol.messagesMatching(isType("update")).stream()
                .map(message -> number(message, "version"))
                .toList();
        assertThat(carolVersions).containsExactly(1L, 2L);
        assertThat(carol.messagesMatching(updateWith(2, "bob-v2"))).hasSize(1);
        List<JsonNode> carolV2 = carol.messagesMatching(message -> isType("update").test(message)
                && number(message, "version") == 2);
        assertThat(carolV2).hasSize(1);
        assertThat(text(carolV2.get(0).get("cell"), "value")).isEqualTo("bob-v2");

        JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
        assertThat(number(snapshot, "version")).isEqualTo(2);
        JsonNode cell = findCell(snapshot, table.rowId(), "c1");
        assertThat(text(cell, "value")).isEqualTo("bob-v2");
        assertThat(text(cell, "editActor")).isEqualTo("bob");
        assertThat(number(cell, "editVersion")).isEqualTo(2);
    }

    /** Проверяет конфликт для проигравшей правки, пришедшей второй. */
    @Test
    void loserArrivingSecondGetsConflictAndStateUnchanged() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        WsTestClient bob = connect("bob");
        WsTestClient carol = connect("carol");
        subscribe(alice, table.tableId());
        subscribe(bob, table.tableId());
        subscribe(carol, table.tableId());

        Map<String, Object> bobEdit = editMessage(table.tableId(), table.rowId(), "c1", "bob-v1", 0, 2000);
        bob.send(bobEdit);
        JsonNode bobResult = bob.awaitMessage(resultFor(editIdOf(bobEdit)), TIMEOUT);
        assertThat(bobResult.get("applied").booleanValue()).isTrue();
        assertThat(number(bobResult, "version")).isEqualTo(1);

        Map<String, Object> aliceEdit = editMessage(table.tableId(), table.rowId(), "c1", "alice-late", 0, 1000);
        alice.send(aliceEdit);
        JsonNode conflict = alice.awaitMessage(conflictFor(editIdOf(aliceEdit)), TIMEOUT);
        assertThat(text(conflict, "reason")).isEqualTo("LOST_TIEBREAK");
        assertThat(number(conflict, "version")).isEqualTo(1);
        assertThat(number(conflict, "yourBaseVersion")).isZero();
        assertThat(text(conflict.get("cell"), "value")).isEqualTo("bob-v1");
        assertThat(text(conflict.get("cell"), "editActor")).isEqualTo("bob");
        assertThat(alice.messagesMatching(resultFor(editIdOf(aliceEdit)))).isEmpty();

        JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
        assertThat(number(snapshot, "version")).isEqualTo(1);
        assertThat(text(findCell(snapshot, table.rowId(), "c1"), "value")).isEqualTo("bob-v1");

        JsonNode carolUpdate = carol.awaitMessage(updateWith(1, "bob-v1"), TIMEOUT);
        assertThat(text(carolUpdate.get("cell"), "editActor")).isEqualTo("bob");
        assertThat(carol.messagesMatching(isType("update"))).hasSize(1);

        Map<String, Object> retry = editMessage(table.tableId(), table.rowId(), "c1", "alice-late", 0, 1000);
        alice.send(retry);
        JsonNode retryConflict = alice.awaitMessage(conflictFor(editIdOf(retry)), TIMEOUT);
        assertThat(text(retryConflict, "reason")).isEqualTo("LOST_TIEBREAK");
        assertThat(text(retryConflict.get("cell"), "value")).isEqualTo("bob-v1");
    }

    /** Проверяет разрешение конфликта по actor при равных baseVersion и clientTs. */
    @Test
    void equalClientTsIsBrokenByActorLexicographically() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        WsTestClient bob = connect("bob");
        subscribe(alice, table.tableId());
        subscribe(bob, table.tableId());

        Map<String, Object> bobEdit = editMessage(table.tableId(), table.rowId(), "c1", "bob-c1", 0, 5000);
        bob.send(bobEdit);
        JsonNode bobResult = bob.awaitMessage(resultFor(editIdOf(bobEdit)), TIMEOUT);
        assertThat(bobResult.get("applied").booleanValue()).isTrue();
        assertThat(number(bobResult, "version")).isEqualTo(1);

        Map<String, Object> aliceEdit = editMessage(table.tableId(), table.rowId(), "c1", "alice-c1", 0, 5000);
        alice.send(aliceEdit);
        JsonNode conflict = alice.awaitMessage(conflictFor(editIdOf(aliceEdit)), TIMEOUT);
        assertThat(text(conflict, "reason")).isEqualTo("LOST_TIEBREAK");
        assertThat(text(conflict.get("cell"), "value")).isEqualTo("bob-c1");
        assertThat(text(conflict.get("cell"), "editActor")).isEqualTo("bob");
        assertThat(number(conflict, "version")).isEqualTo(1);

        Map<String, Object> aliceFirst = editMessage(table.tableId(), table.rowId(), "c2", "alice-c2", 0, 6000);
        alice.send(aliceFirst);
        JsonNode aliceResult = alice.awaitMessage(resultFor(editIdOf(aliceFirst)), TIMEOUT);
        assertThat(aliceResult.get("applied").booleanValue()).isTrue();
        assertThat(number(aliceResult, "version")).isEqualTo(2);

        Map<String, Object> bobSecond = editMessage(table.tableId(), table.rowId(), "c2", "bob-c2", 0, 6000);
        bob.send(bobSecond);
        JsonNode bobSecondResult = bob.awaitMessage(resultFor(editIdOf(bobSecond)), TIMEOUT);
        assertThat(bobSecondResult.get("applied").booleanValue()).isTrue();
        assertThat(number(bobSecondResult, "version")).isEqualTo(3);

        JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
        assertThat(number(snapshot, "version")).isEqualTo(3);
        assertThat(text(findCell(snapshot, table.rowId(), "c1"), "value")).isEqualTo("bob-c1");
        assertThat(text(findCell(snapshot, table.rowId(), "c2"), "value")).isEqualTo("bob-c2");
    }

    /** Проверяет, что версия растёт на 1 на каждую применённую правку. */
    @Test
    void versionIncreasesByExactlyOnePerAppliedEdit() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        subscribe(alice, table.tableId());
        String ownerToken = TestJwtConfig.token("owner");

        for (int i = 1; i <= 4; i++) {
            Map<String, Object> edit = editMessage(table.tableId(), table.rowId(), "c1", "v" + i, 0, i);
            alice.send(edit);
            JsonNode result = alice.awaitMessage(resultFor(editIdOf(edit)), TIMEOUT);
            assertThat(result.get("applied").booleanValue()).isTrue();
            assertThat(number(result, "version")).as("версия после правки #%d", i).isEqualTo(i);
            assertThat(number(rest.snapshot(ownerToken, table.tableId().toString()), "version"))
                    .as("версия в REST после правки #%d", i).isEqualTo(i);
            alice.awaitMessage(updateWith(i, "v" + i), TIMEOUT);
        }

        UUID secondRowId = UUID.fromString(JsonSupport.text(
                rest.snapshot(ownerToken, table.tableId().toString()).get("rows").get(1), "rowId"));
        Map<String, Object> edit = editMessage(table.tableId(), secondRowId, "c2", "v5", 4, 100);
        alice.send(edit);
        JsonNode result = alice.awaitMessage(resultFor(editIdOf(edit)), TIMEOUT);
        assertThat(result.get("applied").booleanValue()).isTrue();
        assertThat(number(result, "version")).isEqualTo(5);

        List<Long> updates = alice.messagesMatching(isType("update")).stream()
                .map(message -> number(message, "version"))
                .toList();
        assertThat(updates).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    /** Проверяет ошибки валидации правки. */
    @Test
    void invalidEditsReturnExpectedErrorCodes() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        subscribe(alice, table.tableId());

        alice.send(editMessage(table.tableId(), table.rowId(), "nope", "x", 0, 1000));
        JsonNode unknownColumn = alice.awaitMessage(errorCode("UNKNOWN_COLUMN"), TIMEOUT);
        assertThat(text(unknownColumn, "type")).isEqualTo("error");

        alice.send(editMessage(table.tableId(), table.rowId(), "c1", "x", 5, 1000));
        JsonNode futureBase = alice.awaitMessage(errorCode("FUTURE_BASE_VERSION"), TIMEOUT);
        assertThat(text(futureBase, "type")).isEqualTo("error");

        alice.send(editMessage(table.tableId(), UUID.randomUUID(), "c1", "x", 0, 1000));
        JsonNode cellNotFound = alice.awaitMessage(errorCode("CELL_NOT_FOUND"), TIMEOUT);
        assertThat(text(cellNotFound, "type")).isEqualTo("error");

        JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
        assertThat(number(snapshot, "version")).isZero();
        assertThat(alice.messagesMatching(isType("result"))).isEmpty();
    }
}
