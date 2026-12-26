package com.tomatolive.tracking.api.dto;

import com.tomatolive.order.domain.OrderStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal envelope representing a single SSE event ready to queue/send.
 * `id` is null for non-milestone events (`location`, degraded `snapshot`) so the client
 * retains its last valid milestone Redis Stream ID as `Last-Event-ID`.
 */
public record TrackingEvent(
        String id,
        String eventName,
        String jsonData,
        OrderStatus status,
        Instant eventTimestamp,
        UUID riderId,
        Instant locationTimestamp,
        boolean critical
) {
    public static int statusRank(OrderStatus status) {
        if (status == null) {
            return 0;
        }
        return switch (status) {
            case PLACED -> 1;
            case ACCEPTED -> 2;
            case READY -> 3;
            case PICKED_UP -> 4;
            case DELIVERED -> 5;
            case CANCELLED -> 6;
        };
    }

    /**
     * Compares two Redis Stream IDs (`<ms>-<seq>`). Returns <0, 0, or >0.
     */
    public static int compareStreamIds(String a, String b) {
        long[] pa = parseStreamId(a);
        long[] pb = parseStreamId(b);
        if (pa == null || pb == null) {
            throw new IllegalArgumentException("Invalid Redis Stream ID format");
        }
        int cmpMs = Long.compare(pa[0], pb[0]);
        return cmpMs != 0 ? cmpMs : Long.compare(pa[1], pb[1]);
    }

    public static long[] parseStreamId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        int dash = id.indexOf('-');
        if (dash <= 0 || dash >= id.length() - 1) {
            return null;
        }
        try {
            long ms = Long.parseLong(id.substring(0, dash).trim());
            long seq = Long.parseLong(id.substring(dash + 1).trim());
            if (ms < 0 || seq < 0) {
                return null;
            }
            return new long[]{ms, seq};
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
