package ru.example.table_edit_service;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.example.table_edit_service.support.JsonSupport.number;
import static ru.example.table_edit_service.support.JsonSupport.text;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import ru.example.table_edit_service.event.InMemoryBroker;
import ru.example.table_edit_service.event.InMemoryTableEventBus;
import ru.example.table_edit_service.event.TableEvent;
import ru.example.table_edit_service.model.CellState;
import ru.example.table_edit_service.support.TestJwtConfig;
import ru.example.table_edit_service.support.WsTestClient;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwtConfig.class)
class ClusterFanoutIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    InMemoryBroker broker;

    /** Проверяет доставку события из шины другого пода локальным подписчикам. */
    @Test
    void eventFromAnotherPodIsDispatchedToLocalSubscribers() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        WsTestClient bob = connect("bob");
        subscribe(alice, table.tableId());
        subscribe(bob, table.tableId());

        CellState remoteCell = new CellState(table.rowId(), "c1", "from-pod-2", 0, 123, "remote-actor", 1);
        TableEvent remoteEvent = new TableEvent(table.tableId(), 1, remoteCell, "remote-edit-1",
                "remote-actor", "pod-2");

        InMemoryTableEventBus otherPod = new InMemoryTableEventBus("pod-2", broker);
        try {
            otherPod.publish(remoteEvent);

            for (WsTestClient client : List.of(alice, bob)) {
                JsonNode update = client.awaitMessage(updateWith(1, "from-pod-2"), TIMEOUT);
                assertThat(number(update, "version")).isEqualTo(1);
                assertThat(text(update, "nodeId")).isEqualTo("pod-2");
                assertThat(text(update, "actor")).isEqualTo("remote-actor");
                assertThat(text(update, "editId")).isEqualTo("remote-edit-1");
                assertThat(text(update.get("cell"), "editActor")).isEqualTo("remote-actor");
                assertThat(client.messagesMatching(isType("result"))).isEmpty();
            }

            JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
            assertThat(number(snapshot, "version")).isZero();
            JsonNode cell = findCell(snapshot, table.rowId(), "c1");
            assertThat(text(cell, "value")).isEmpty();
            assertThat(number(cell, "editVersion")).isZero();
        } finally {
            otherPod.close();
        }
    }

    /** Проверяет, что устаревшее событие из шины не рассылается подписчику. */
    @Test
    void staleBusEventIsNotSentToSubscriber() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        subscribe(alice, table.tableId());

        CellState staleCell = new CellState(table.rowId(), "c1", "stale", 0, 10, "remote-actor", 0);
        TableEvent staleEvent = new TableEvent(table.tableId(), 0, staleCell, "stale-edit", "remote-actor", "pod-2");

        InMemoryTableEventBus otherPod = new InMemoryTableEventBus("pod-2", broker);
        try {
            otherPod.publish(staleEvent);
            alice.awaitNoMessage(isType("update"), java.time.Duration.ofMillis(400));
        } finally {
            otherPod.close();
        }
    }
}
