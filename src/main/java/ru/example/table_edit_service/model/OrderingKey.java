package ru.example.table_edit_service.model;

/** Ключ правки ячейки. */
public record OrderingKey(long baseVersion, long clientTs, String actor) {}
