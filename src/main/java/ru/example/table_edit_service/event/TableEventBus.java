package ru.example.table_edit_service.event;

import java.util.function.Consumer;

public interface TableEventBus {
    void publish(TableEvent event);
    Runnable subscribe(Consumer<TableEvent> listener);
    String nodeId();
}
