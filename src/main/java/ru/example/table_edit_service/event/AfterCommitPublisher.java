package ru.example.table_edit_service.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Публикует закоммиченные правки. */
@Component
public class AfterCommitPublisher {
    private static final Logger log = LoggerFactory.getLogger(AfterCommitPublisher.class);

    private final TableEventBus bus;

    public AfterCommitPublisher(TableEventBus bus) {
        this.bus = bus;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void publish(TableEvent event) {
        try {
            bus.publish(event);
        } catch (RuntimeException e) {
            log.error("Не опубликована версия {} таблицы {}; изменение сохранено в журнале",
                    event.version(), event.tableId(), e);
        }
    }
}
