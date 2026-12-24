package ru.example.table_edit_service.model;

public record EditResult(Status status, long version, CellState cell, Reason reason) {
    public enum Status { APPLIED, CONFLICT, REJECTED }
    public enum Reason {
        LOST_TIEBREAK, STALE_BASE_VERSION, FUTURE_BASE_VERSION, CELL_NOT_FOUND, UNKNOWN_COLUMN
    }
}
