package com.tomatolive.eval.dto;

import java.util.List;
import java.util.UUID;

/**
 * Exact official response payload for POST /api/eval/actors.
 */
public record EvalActorsResponse(
        List<RiderActor> riders,
        List<RestaurantActor> restaurants,
        List<CustomerActor> customers
) {
    public record RiderActor(
            UUID id,
            String token,
            int capacity
    ) {
    }

    public record RestaurantActor(
            UUID id,
            String token
    ) {
    }

    public record CustomerActor(
            UUID id,
            String token
    ) {
    }
}
