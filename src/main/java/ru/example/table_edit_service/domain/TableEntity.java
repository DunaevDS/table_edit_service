package ru.example.table_edit_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "table_doc")
public class TableEntity {
    @Id
    private UUID id;
    @Column(nullable = false, length = 200)
    private String name;
    @Column(name = "column_keys", nullable = false, length = 1024)
    private String columnKeys;
    @Column(nullable = false)
    private long version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TableEntity() {}

    public TableEntity(UUID id, String name, String columnKeys, Instant now) {
        this.id = id;
        this.name = name;
        this.columnKeys = columnKeys;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public String getColumnKeys() { return columnKeys; }
    public long getVersion() { return version; }

    /** Выдаёт очередную версию таблицы. */
    public long advanceVersion(Instant now) {
        version = Math.incrementExact(version);
        updatedAt = now;
        return version;
    }
}
