package ru.example.table_edit_service.model;

public record EventView(long version, String eventType, String actor, String editId) {}
