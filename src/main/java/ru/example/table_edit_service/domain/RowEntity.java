package ru.example.table_edit_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "table_row")
public class RowEntity {
    @Id
    private UUID id;
    @Column(name = "table_id", nullable = false)
    private UUID tableId;
    @Column(name = "row_index", nullable = false)
    private int rowIndex;

    protected RowEntity() {}

    public RowEntity(UUID id, UUID tableId, int rowIndex) {
        this.id = id;
        this.tableId = tableId;
        this.rowIndex = rowIndex;
    }

    public UUID getId() { return id; }
    public int getRowIndex() { return rowIndex; }
}
