package ru.example.table_edit_service.event;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class EventSubscribers {
    private static final Logger log = LoggerFactory.getLogger(EventSubscribers.class);
    private final CopyOnWriteArrayList<Consumer<TableEvent>> listeners = new CopyOnWriteArrayList<>();

    Runnable add(Consumer<TableEvent> listener) {
        Objects.requireNonNull(listener);
        Consumer<TableEvent> registration = listener::accept;
        listeners.add(registration);
        return () -> listeners.remove(registration);
    }

    void dispatch(TableEvent event) {
        for (var listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException e) {
                log.warn("Подписчик не обработал версию {} таблицы {}", event.version(), event.tableId(), e);
            }
        }
    }
}
