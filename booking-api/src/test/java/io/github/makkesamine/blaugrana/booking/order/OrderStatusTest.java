package io.github.makkesamine.blaugrana.booking.order;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderStatusTest {

    @Test
    void onlyCreatedCanChangeAndNeverBackToCreated() {
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                boolean expected = from == OrderStatus.CREATED && to != OrderStatus.CREATED;
                assertThat(from.canTransitionTo(to)).as("%s -> %s", from, to).isEqualTo(expected);
            }
        }
    }

    @Test
    void everyFinalStateRefusesEveryTransition() {
        for (OrderStatus from : new OrderStatus[] {OrderStatus.PAID, OrderStatus.FAILED, OrderStatus.EXPIRED, OrderStatus.CANCELED}) {
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(from.canTransitionTo(to)).isFalse();
            }
        }
    }
}
