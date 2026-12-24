package ru.example.table_edit_service.event;

import java.util.UUID;
import ru.example.table_edit_service.model.CellState;

public record TableEvent(UUID tableId, long version, CellState cell, String editId, String actor,
                         String nodeId) {}
