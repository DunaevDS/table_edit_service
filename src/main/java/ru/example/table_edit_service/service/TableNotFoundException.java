package ru.example.table_edit_service.service;

import java.util.UUID;

public class TableNotFoundException extends RuntimeException {
    public TableNotFoundException(UUID tableId) {
        super("Таблица не найдена: " + tableId);
    }
}
