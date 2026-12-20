package io.github.makkesamine.blaugrana.booking.order;

/** The life of an order. Only CREATED can change; every other state is final. */
public enum OrderStatus {
    CREATED, PAID, FAILED, EXPIRED, CANCELED;

    public boolean canTransitionTo(OrderStatus target) {
        return this == CREATED && target != CREATED;
    }
}
