package com.tomatolive.tracking.service;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class HaversineEtaProviderTest {

    private final HaversineEtaProvider provider = new HaversineEtaProvider(TrackingProperties.defaults());

    private static final BigDecimal REST_LAT = new BigDecimal("17.385000");
    private static final BigDecimal REST_LNG = new BigDecimal("78.486700");
    private static final BigDecimal DEL_LAT = new BigDecimal("17.405000");
    private static final BigDecimal DEL_LNG = new BigDecimal("78.506700");

    @Test
    void returnsZeroForDeliveredAndNullWhenDeliveryCoordsMissing() {
        UUID orderId = UUID.randomUUID();
        Instant now = Instant.now();

        EtaPayload delivered = provider.calculateEta(
                orderId, OrderStatus.DELIVERED, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG, null, null, true, now
        );
        assertThat(delivered.seconds()).isZero();
        assertThat(delivered.minutes()).isZero();

        EtaPayload missing = provider.calculateEta(
                orderId, OrderStatus.PICKED_UP, REST_LAT, REST_LNG, null, null, REST_LAT, REST_LNG, true, now
        );
        assertThat(missing).isNull();
    }

    @Test
    void decreasesAcrossLifecycleStages() {
        UUID orderId = UUID.randomUUID();
        Instant now = Instant.now();

        EtaPayload placed = provider.calculateEta(
                orderId, OrderStatus.PLACED, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG, null, null, true, now
        );
        EtaPayload readyUnassigned = provider.calculateEta(
                orderId, OrderStatus.READY, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG, null, null, true, now
        );
        EtaPayload pickedUp = provider.calculateEta(
                orderId, OrderStatus.PICKED_UP, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG, REST_LAT, REST_LNG, true, now
        );

        assertThat(placed.seconds()).isGreaterThan(readyUnassigned.seconds());
        assertThat(readyUnassigned.seconds()).isGreaterThan(pickedUp.seconds());
        assertThat(pickedUp.source()).isEqualTo("HAVERSINE");
    }

    @Test
    void throttlesGpsRecomputationWhenMoveSmallAndWithinInterval() {
        UUID orderId = UUID.randomUUID();
        Instant t0 = Instant.now();

        EtaPayload first = provider.calculateEta(
                orderId, OrderStatus.PICKED_UP, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG,
                new BigDecimal("17.390000"), new BigDecimal("78.490000"), false, t0
        );
        // Tiny move (~11m) after 5s -> returns cached ETA
        EtaPayload cached = provider.calculateEta(
                orderId, OrderStatus.PICKED_UP, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG,
                new BigDecimal("17.390100"), new BigDecimal("78.490000"), false, t0.plusSeconds(5)
        );
        assertThat(cached.calculatedAt()).isEqualTo(first.calculatedAt());

        // Move > 100m -> recomputes immediately
        EtaPayload moved = provider.calculateEta(
                orderId, OrderStatus.PICKED_UP, REST_LAT, REST_LNG, DEL_LAT, DEL_LNG,
                new BigDecimal("17.395000"), new BigDecimal("78.495000"), false, t0.plusSeconds(6)
        );
        assertThat(moved.calculatedAt()).isEqualTo(t0.plusSeconds(6));
    }
}
