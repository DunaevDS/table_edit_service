package ru.example.table_edit_service.event;

import jakarta.annotation.PreDestroy;
import java.util.function.Consumer;

public class InMemoryTableEventBus implements TableEventBus {
    private final String nodeId;
    private final InMemoryBroker broker;
    private final EventSubscribers subscribers = new EventSubscribers();

    public InMemoryTableEventBus(String nodeId, InMemoryBroker broker) {
        this.nodeId = nodeId;
        this.broker = broker;
        broker.register(this);
    }

    @Override
    public String nodeId() { return nodeId; }

    @Override
    public void publish(TableEvent event) { broker.publish(event); }

    @Override
    public Runnable subscribe(Consumer<TableEvent> listener) { return subscribers.add(listener); }

    void receive(TableEvent event) { subscribers.dispatch(event); }

    @PreDestroy
    public void close() { broker.unregister(this); }
}
