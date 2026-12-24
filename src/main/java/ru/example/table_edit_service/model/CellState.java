package ru.example.table_edit_service.model;

import java.util.UUID;

public record CellState(UUID rowId, String column, String value, long editBaseVersion,
                        long editTs, String editActor, long editVersion) {}
