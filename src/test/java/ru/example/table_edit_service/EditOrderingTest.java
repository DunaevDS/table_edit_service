package ru.example.table_edit_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.example.table_edit_service.model.OrderingKey;
import ru.example.table_edit_service.service.EditOrdering;

/** Фиксирует приоритет каждого поля ключа независимо от БД и порядка доставки. */
class EditOrderingTest {

    private static OrderingKey key(long baseVersion, long clientTs, String actor) {
        return new OrderingKey(baseVersion, clientTs, actor);
    }

    @Test
    void ordersByBaseVersionThenClientTsThenActor() {
        assertThat(EditOrdering.compare(key(1, 0, "a"), key(0, Long.MAX_VALUE, "zzzz"))).isPositive();
        assertThat(EditOrdering.compare(key(0, 200, "a"), key(0, 199, "zzzz"))).isPositive();
        assertThat(EditOrdering.compare(key(0, 5, "bob"), key(0, 5, "alice"))).isPositive();
        assertThat(EditOrdering.compare(key(0, 5, "alice"), key(0, 5, "bob"))).isNegative();
        assertThat(EditOrdering.compare(key(0, 5, "a"), key(0, 5, "Z"))).isPositive();
        assertThat(EditOrdering.compare(key(3, 7, "alice"), key(3, 7, "alice"))).isZero();
    }

    @Test
    void loserIsNotGreaterThanCurrent() {
        assertThat(EditOrdering.compare(key(0, 1000, "alice"), key(0, 2000, "bob"))).isNegative();
        assertThat(EditOrdering.compare(key(0, 2000, "alice"), key(0, 2000, "bob"))).isNegative();
        assertThat(EditOrdering.compare(key(0, 2000, "bob"), key(0, 2000, "bob"))).isZero();
    }

    @Test
    void compareIsAntisymmetricAndTransitiveOnKeySet() {
        List<OrderingKey> keys = List.of(
                key(2, 5, "b"),
                key(1, 9, "z"),
                key(2, 5, "a"),
                key(2, 7, "a"),
                key(0, 0, "a"),
                key(2, 5, "a")
        );

        for (OrderingKey a : keys) {
            for (OrderingKey b : keys) {
                int ab = Integer.signum(EditOrdering.compare(a, b));
                int ba = Integer.signum(EditOrdering.compare(b, a));
                assertThat(ab).as("антисимметричность для %s и %s", a, b).isEqualTo(-ba);
            }
        }

        for (OrderingKey a : keys) {
            for (OrderingKey b : keys) {
                for (OrderingKey c : keys) {
                    if (EditOrdering.compare(a, b) <= 0 && EditOrdering.compare(b, c) <= 0) {
                        assertThat(EditOrdering.compare(a, c))
                                .as("транзитивность для %s <= %s <= %s", a, b, c)
                                .isLessThanOrEqualTo(0);
                    }
                }
            }
        }

        List<OrderingKey> sorted = new ArrayList<>(keys);
        sorted.sort(EditOrdering.COMPARATOR);
        List<OrderingKey> expected = List.of(
                key(0, 0, "a"),
                key(1, 9, "z"),
                key(2, 5, "a"),
                key(2, 5, "a"),
                key(2, 5, "b"),
                key(2, 7, "a")
        );
        assertThat(sorted).containsExactlyElementsOf(expected);

        for (OrderingKey a : keys) {
            for (OrderingKey b : keys) {
                assertThat(Integer.signum(EditOrdering.COMPARATOR.compare(a, b)))
                        .isEqualTo(Integer.signum(EditOrdering.compare(a, b)));
            }
        }

        Comparator<OrderingKey> comparator = EditOrdering.COMPARATOR;
        assertThat(comparator.compare(key(0, 0, "a"), key(2, 7, "a"))).isNegative();
    }
}
