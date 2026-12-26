package com.tomatolive.order.service;

import com.tomatolive.order.api.dto.CreateOrderRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderRequestHasherTest {

    @Test
    void sameItemsInDifferentOrderProduceIdenticalHash() {
        UUID restId = UUID.randomUUID();
        UUID itemA = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        UUID itemB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

        String h1 = OrderRequestHasher.hash(
                restId,
                List.of(new CreateOrderRequest.OrderItemInput(itemA, 1),
                        new CreateOrderRequest.OrderItemInput(itemB, 2)),
                "12 Main St", new BigDecimal("17.385"), new BigDecimal("78.4867")
        );
        String h2 = OrderRequestHasher.hash(
                restId,
                List.of(new CreateOrderRequest.OrderItemInput(itemB, 2),
                        new CreateOrderRequest.OrderItemInput(itemA, 1)),
                "  12 Main St  ", new BigDecimal("17.385000"), new BigDecimal("78.486700")
        );

        assertThat(h1).hasSize(64).isEqualTo(h2);
    }

    @Test
    void changingAddressOrQuantityProducesDifferentHash() {
        UUID restId = UUID.randomUUID();
        UUID itemA = UUID.randomUUID();

        String base = OrderRequestHasher.hash(
                restId,
                List.of(new CreateOrderRequest.OrderItemInput(itemA, 1)),
                "Addr 1", null, null
        );
        String diffQty = OrderRequestHasher.hash(
                restId,
                List.of(new CreateOrderRequest.OrderItemInput(itemA, 2)),
                "Addr 1", null, null
        );
        String diffAddr = OrderRequestHasher.hash(
                restId,
                List.of(new CreateOrderRequest.OrderItemInput(itemA, 1)),
                "Addr 2", null, null
        );

        assertThat(diffQty).isNotEqualTo(base);
        assertThat(diffAddr).isNotEqualTo(base);
    }
}
