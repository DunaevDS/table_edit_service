package ru.example.table_edit_service.event;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/** Общий брокер для шин в одной JVM. */
public class InMemoryBroker {
    private final Set<InMemoryTableEventBus> buses = new CopyOnWriteArraySet<>();

    void register(InMemoryTableEventBus bus) { buses.add(bus); }
    void unregister(InMemoryTableEventBus bus) { buses.remove(bus); }

    void publish(TableEvent event) {
        buses.forEach(bus -> bus.receive(event));
    }
}
