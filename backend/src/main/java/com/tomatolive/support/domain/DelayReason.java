package com.tomatolive.support.domain;

/**
 * Evidence-based delay reason codes derived strictly from persisted PostgreSQL state
 * and separately timestamped Redis rider location metadata.
 */
public enum DelayReason {
    NONE,
    PAYMENT_AWAITING_CUSTOMER,
    PAYMENT_FAILED,
    PAYMENT_PROCESSING_DELAY,
    RESTAURANT_PREPARATION_DELAY,
    NO_RIDER_AVAILABLE,
    RIDER_ASSIGNMENT_DELAY,
    LOCATION_DATA_STALE,
    RIDER_MOVEMENT_DELAY,
    UNKNOWN
}
