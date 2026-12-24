package ru.example.table_edit_service.model;

import java.util.UUID;

public record EditCommand(String editId, UUID tableId, UUID rowId, String column, String value,
                          long baseVersion, long clientTs, String actor) {
    public OrderingKey key() {
        return new OrderingKey(baseVersion, clientTs, actor);
    }
}
