package ru.example.table_edit_service.ws;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import ru.example.table_edit_service.event.TableEvent;
import ru.example.table_edit_service.event.TableEventBus;

/** Рассылает события таблиц подписчикам через WebSocket. */
@Component
public class WsBroadcastListener {
    private final TableEventBus bus;
    private final WsSessionRegistry sessions;
    private Runnable unsubscribe;

    public WsBroadcastListener(TableEventBus bus, WsSessionRegistry sessions) {
        this.bus = bus;
        this.sessions = sessions;
    }

    @PostConstruct
    void start() { unsubscribe = bus.subscribe(this::broadcast); }

    @PreDestroy
    void stop() { unsubscribe.run(); }

    private void broadcast(TableEvent event) {
        sessions.broadcast(event.tableId(), event.version(), new WsMessages.Update("update", event.tableId(),
                event.version(), event.cell(), event.editId(), event.actor(), event.nodeId()));
    }
}
