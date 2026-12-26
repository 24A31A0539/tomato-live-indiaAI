package com.tomatolive.order.service;

import com.tomatolive.order.api.dto.OrderResponse;

public record OrderCreationResult(
        OrderResponse order,
        boolean replay
) {
}
