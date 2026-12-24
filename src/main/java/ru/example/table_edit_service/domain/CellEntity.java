package ru.example.table_edit_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import ru.example.table_edit_service.model.CellState;
import ru.example.table_edit_service.model.OrderingKey;

@Entity
@Table(name = "table_cell")
public class CellEntity {
    @Id
    private UUID id;
    @Column(name = "row_id", nullable = false)
    private UUID rowId;
    @Column(name = "col_key", nullable = false, length = 64)
    private String colKey;
    @Column(name = "cell_value", length = 20000)
    private String value;
    @Column(name = "edit_base_version", nullable = false)
    private long editBaseVersion = -1;
    @Column(name = "edit_ts", nullable = false)
    private long editTs;
    @Column(name = "edit_actor", nullable = false, length = 128)
    private String editActor = "";
    @Column(name = "edit_version", nullable = false)
    private long editVersion;

    protected CellEntity() {}

    public CellEntity(UUID id, UUID rowId, String colKey) {
        this.id = id;
        this.rowId = rowId;
        this.colKey = colKey;
    }

    public OrderingKey orderingKey() {
        return new OrderingKey(editBaseVersion, editTs, editActor);
    }

    public void edit(String value, OrderingKey key, long version) {
        this.value = value;
        this.editBaseVersion = key.baseVersion();
        this.editTs = key.clientTs();
        this.editActor = key.actor();
        this.editVersion = version;
    }

    public CellState state() {
        return new CellState(rowId, colKey, value, editBaseVersion, editTs, editActor, editVersion);
    }
}
