package ru.example.table_edit_service.model;

import java.util.List;
import java.util.UUID;

public record TableSnapshot(UUID tableId, long version, List<String> columns, List<Row> rows,
                            List<CellState> cells, List<EventView> events) {
    public record Row(UUID rowId, int rowIndex) {}
}
