package ru.example.table_edit_service.service;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.example.table_edit_service.config.AppProperties;
import ru.example.table_edit_service.domain.CellEntity;
import ru.example.table_edit_service.domain.EventEntity;
import ru.example.table_edit_service.domain.RowEntity;
import ru.example.table_edit_service.domain.TableEntity;
import ru.example.table_edit_service.event.TableEvent;
import ru.example.table_edit_service.model.CellState;
import ru.example.table_edit_service.model.EditCommand;
import ru.example.table_edit_service.model.EditResult;
import ru.example.table_edit_service.model.EventView;
import ru.example.table_edit_service.model.TableSnapshot;
import ru.example.table_edit_service.repository.CellRepository;
import ru.example.table_edit_service.repository.EventRepository;
import ru.example.table_edit_service.repository.RowRepository;
import ru.example.table_edit_service.repository.TableRepository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import static ru.example.table_edit_service.model.EditResult.Reason.*;
import static ru.example.table_edit_service.model.EditResult.Status.*;

/** Управляет состоянием таблицы и журналом правок. */
@Service
public class TableEditService {
    private static final String CELL_UPDATED = "cell_updated";
    private static final int MAX_ROWS = 500;
    private static final int MAX_COLUMNS = 50;
    private static final int MAX_CELLS = 5000;
    private static final int MAX_EDIT_ID_LENGTH = 128;
    private static final TypeReference<List<String>> COLUMNS = new TypeReference<>() {};

    private final TableRepository tables;
    private final RowRepository rows;
    private final CellRepository cells;
    private final EventRepository events;
    private final EntityManager entityManager;
    private final ObjectMapper json;
    private final ApplicationEventPublisher publisher;
    private final AppProperties properties;

    public TableEditService(TableRepository tables, RowRepository rows, CellRepository cells,
                            EventRepository events, EntityManager entityManager, ObjectMapper json,
                            ApplicationEventPublisher publisher, AppProperties properties) {
        this.tables = tables;
        this.rows = rows;
        this.cells = cells;
        this.events = events;
        this.entityManager = entityManager;
        this.json = json;
        this.publisher = publisher;
        this.properties = properties;
    }

    /** Создаёт таблицу с пустыми ячейками. */
    @Transactional
    public TableSnapshot createTable(String name, int rowCount, List<String> columns) {
        if (rowCount < 1 || rowCount > MAX_ROWS) {
            throw new IllegalArgumentException("Число строк должно быть от 1 до " + MAX_ROWS);
        }
        if (columns == null || columns.isEmpty() || columns.size() > MAX_COLUMNS) {
            throw new IllegalArgumentException("Число столбцов должно быть от 1 до " + MAX_COLUMNS);
        }
        if (rowCount * columns.size() > MAX_CELLS) {
            throw new IllegalArgumentException("В таблице должно быть не более " + MAX_CELLS + " ячеек");
        }
        if (name == null || name.isBlank() || name.length() > 200
                || columns.stream().anyMatch(key -> key == null || key.isBlank() || key.length() > 64
                        || key.indexOf('\0') >= 0)
                || new HashSet<>(columns).size() != columns.size() || name.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Некорректные имя или ключи столбцов");
        }
        String columnKeys = json.writeValueAsString(columns);
        if (columnKeys.length() > 1024) {
            throw new IllegalArgumentException("Ключи столбцов не помещаются в схему таблицы");
        }

        UUID tableId = UUID.randomUUID();
        entityManager.persist(new TableEntity(tableId, name, columnKeys, Instant.now()));
        List<TableSnapshot.Row> rowStates = new ArrayList<>();
        List<CellState> cellStates = new ArrayList<>();
        for (int i = 0; i < rowCount; i++) {
            UUID rowId = UUID.randomUUID();
            entityManager.persist(new RowEntity(rowId, tableId, i));
            rowStates.add(new TableSnapshot.Row(rowId, i));
        }
        for (var row : rowStates) {
            for (String column : columns) {
                CellEntity cell = new CellEntity(UUID.randomUUID(), row.rowId(), column);
                entityManager.persist(cell);
                cellStates.add(cell.state());
            }
        }
        return new TableSnapshot(tableId, 0, List.copyOf(columns), List.copyOf(rowStates),
                List.copyOf(cellStates), List.of());
    }

    /** Применяет правку ячейки. */
    @Transactional
    public EditResult apply(EditCommand command) {
        validateEdit(command);
        UUID tableId = command.tableId();
        TableEntity table = tables.findByIdWithLock(tableId).orElseThrow(() -> new TableNotFoundException(tableId));
        long version = table.getVersion();
        if (command.baseVersion() > version) {
            return new EditResult(REJECTED, version, null, FUTURE_BASE_VERSION);
        }
        if (!rows.existsByIdAndTableId(command.rowId(), tableId)) {
            return new EditResult(REJECTED, version, null, CELL_NOT_FOUND);
        }
        if (!columnsOf(table).contains(command.column())) {
            return new EditResult(REJECTED, version, null, UNKNOWN_COLUMN);
        }
        CellEntity cell = cells.findByRowIdAndColKey(command.rowId(), command.column()).orElse(null);
        if (cell == null) {
            return new EditResult(REJECTED, version, null, CELL_NOT_FOUND);
        }
        var candidate = command.key();
        var current = cell.orderingKey();
        if (EditOrdering.compare(candidate, current) <= 0) {
            return new EditResult(CONFLICT, version, cell.state(),
                    candidate.baseVersion() == current.baseVersion() ? LOST_TIEBREAK : STALE_BASE_VERSION);
        }

        Instant now = Instant.now();
        long nextVersion = table.advanceVersion(now);
        cell.edit(command.value(), candidate, nextVersion);
        CellState state = cell.state();
        TableEvent event = new TableEvent(tableId, nextVersion, state, command.editId(), command.actor(),
                properties.cluster().nodeId());
        events.save(new EventEntity(tableId, nextVersion, CELL_UPDATED, json.writeValueAsString(event), now));
        int retention = properties.events().retentionPerTable();
        if (retention >= 0 && nextVersion > retention) {
            events.deleteThroughVersion(tableId, nextVersion - retention);
        }
        publisher.publishEvent(event);
        return new EditResult(APPLIED, nextVersion, state, null);
    }

    /** Возвращает текущую версию таблицы. */
    @Transactional(readOnly = true)
    public long currentVersion(UUID tableId) {
        return tables.findVersionById(tableId).orElseThrow(() -> new TableNotFoundException(tableId));
    }

    /** Возвращает снапшот таблицы и событий. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TableSnapshot snapshot(UUID tableId, Long sinceVersion, int eventLimit) {
        if ((sinceVersion != null && sinceVersion < 0) || eventLimit < 0) {
            throw new IllegalArgumentException("Версия и лимит событий должны быть неотрицательными");
        }
        TableEntity table = tables.findById(tableId).orElseThrow(() -> new TableNotFoundException(tableId));
        var rowStates = rows.findByTableIdOrderByRowIndex(tableId).stream()
                .map(row -> new TableSnapshot.Row(row.getId(), row.getRowIndex())).toList();
        var cellStates = cells.findByTableId(tableId).stream().map(CellEntity::state).toList();
        List<EventView> replay = sinceVersion == null || eventLimit == 0 ? List.of()
                : events.findByTableIdAndVersionGreaterThanOrderByVersion(tableId, sinceVersion,
                        PageRequest.ofSize(eventLimit)).stream().map(this::toEventView).toList();
        return new TableSnapshot(tableId, table.getVersion(), columnsOf(table), rowStates, cellStates, replay);
    }

    private List<String> columnsOf(TableEntity table) {
        return List.copyOf(json.readValue(table.getColumnKeys(), COLUMNS));
    }

    private EventView toEventView(EventEntity entity) {
        TableEvent event = json.readValue(entity.getPayload(), TableEvent.class);
        return new EventView(entity.getVersion(), entity.getEventType(), event.actor(), event.editId());
    }

    private static void validateEdit(EditCommand command) {
        if (command == null || command.tableId() == null || command.rowId() == null
                || command.editId() == null || command.editId().isBlank() || command.baseVersion() < 0
                || command.editId().length() > MAX_EDIT_ID_LENGTH || command.editId().indexOf('\0') >= 0
                || command.column() == null || command.column().isBlank() || command.column().length() > 64
                || command.actor() == null || command.actor().isBlank() || command.actor().length() > 128
                || command.actor().indexOf('\0') >= 0
                || (command.value() != null && (command.value().length() > 20000 || command.value().indexOf('\0') >= 0))) {
            throw new IllegalArgumentException("Некорректная правка ячейки");
        }
    }
}
