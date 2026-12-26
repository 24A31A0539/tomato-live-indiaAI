package com.tomatolive.order.domain;

/**
 * Exact external order lifecycle required by Tomato Live.
 * Payment and dispatch states are tracked separately.
 */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED;

    public boolean isTerminal() {
        return this == DELIVERED || this == CANCELLED;
    }
}
