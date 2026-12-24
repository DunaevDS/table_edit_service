package ru.example.table_edit_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "table_event")
public class EventEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "table_id", nullable = false)
    private UUID tableId;
    @Column(nullable = false)
    private long version;
    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;
    @Column(nullable = false, columnDefinition = "text")
    private String payload;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected EventEntity() {}

    public EventEntity(UUID tableId, long version, String eventType, String payload, Instant createdAt) {
        this.tableId = tableId;
        this.version = version;
        this.eventType = eventType;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    public long getVersion() { return version; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
}
