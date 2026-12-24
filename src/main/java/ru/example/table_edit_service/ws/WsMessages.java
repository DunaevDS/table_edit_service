package ru.example.table_edit_service.ws;

import java.util.List;
import java.util.UUID;
import ru.example.table_edit_service.model.CellState;
import ru.example.table_edit_service.model.EditResult;
import ru.example.table_edit_service.model.EventView;
import ru.example.table_edit_service.model.TableSnapshot;

final class WsMessages {
    private WsMessages() {}

    record Hello(String type, String sessionId, String nodeId, String actor) {}
    record Subscribed(String type, UUID tableId, long fromVersion, long version, int missedEvents) {}
    record Snapshot(String type, UUID tableId, long version, List<String> columns, List<TableSnapshot.Row> rows,
                    List<CellState> cells, List<EventView> events) {
        Snapshot(TableSnapshot snapshot) {
            this("snapshot", snapshot.tableId(), snapshot.version(), snapshot.columns(), snapshot.rows(),
                    snapshot.cells(), snapshot.events());
        }
    }
    record Update(String type, UUID tableId, long version, CellState cell, String editId, String actor,
                  String nodeId) {}
    record Result(String type, String editId, boolean applied, long version, CellState cell) {}
    record Conflict(String type, String editId, long version, CellState cell, EditResult.Reason reason,
                    long yourBaseVersion) {}
    record Error(String type, String code, String message) {}
    record Pong(String type) {}
}
