package ru.example.table_edit_service.service;

import java.util.Comparator;
import ru.example.table_edit_service.model.OrderingKey;

/** Сравнивает ключи правки. */
public final class EditOrdering {
    public static final Comparator<OrderingKey> COMPARATOR = Comparator
            .comparingLong(OrderingKey::baseVersion)
            .thenComparingLong(OrderingKey::clientTs)
            .thenComparing(OrderingKey::actor);

    private EditOrdering() {}

    public static int compare(OrderingKey candidate, OrderingKey current) {
        return COMPARATOR.compare(candidate, current);
    }
}
