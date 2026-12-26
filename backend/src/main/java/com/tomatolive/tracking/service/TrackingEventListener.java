package com.tomatolive.tracking.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.OrderTrackingSnapshotRow;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.api.dto.LocationPayload;
import com.tomatolive.tracking.api.dto.RiderTrackingPayload;
import com.tomatolive.tracking.api.dto.TrackingRiderAssignedPayload;
import com.tomatolive.tracking.api.dto.TrackingStatusPayload;
import com.tomatolive.tracking.event.OrderRiderAssignedEvent;
import com.tomatolive.tracking.event.OrderStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

/**
 * Publishes live tracking events strictly AFTER PostgreSQL commits.
 *
 * Uses a fresh REQUIRES_NEW + READ_COMMITTED single-query read from PostgreSQL before publishing:
 *   - For OrderStatusChangedEvent: computes fresh ETA and publishes authoritative status milestone.
 *   - For OrderRiderAssignedEvent: skips if already DELIVERED; publishes ONLY rider assignment
 *     details (NO order status, status rank, or payment status).
 */
@Component
public class TrackingEventListener {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventListener.class);

    private final OrderRepository orderRepository;
    private final EtaProvider etaProvider;
    private final TrackingEventPublisher publisher;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate freshReadTx;

    public TrackingEventListener(
            OrderRepository orderRepository,
            EtaProvider etaProvider,
            TrackingEventPublisher publisher,
            DispatchProperties dispatchProperties,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.etaProvider = etaProvider;
        this.publisher = publisher;
        this.dispatchProperties = dispatchProperties;

        this.freshReadTx = new TransactionTemplate(transactionManager);
        this.freshReadTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.freshReadTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.freshReadTx.setReadOnly(true);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        try {
            OrderTrackingSnapshotRow row = readFreshSnapshot(event.orderId());
            if (row == null) {
                return;
            }
            Instant now = event.updatedAt() != null ? event.updatedAt() : Instant.now();
            EtaPayload eta = etaProvider.calculateEta(
                    row.getOrderId(),
                    event.status(),
                    row.getRestaurantLat(),
                    row.getRestaurantLng(),
                    row.getDeliveryLat(),
                    row.getDeliveryLng(),
                    row.getRiderLat(),
                    row.getRiderLng(),
                    true,
                    now
            );
            publisher.publishStatus(new TrackingStatusPayload(
                    row.getOrderId(),
                    event.status(),
                    row.getPaymentStatus(),
                    row.getDispatchStatus(),
                    eta,
                    event.updatedAt() != null ? event.updatedAt() : row.getUpdatedAt()
            ));
        } catch (Exception ex) {
            log.warn("Error handling AFTER_COMMIT OrderStatusChangedEvent for order {}: {}",
                    event.orderId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderRiderAssigned(OrderRiderAssignedEvent event) {
        try {
            OrderTrackingSnapshotRow row = readFreshSnapshot(event.orderId());
            if (row == null || row.getStatus().isTerminal() || row.getRiderId() == null) {
                return;
            }
            Instant now = event.assignedAt() != null ? event.assignedAt() : Instant.now();
            RiderTrackingPayload rider = buildRiderPayload(row, now);
            EtaPayload eta = etaProvider.calculateEta(
                    row.getOrderId(),
                    row.getStatus(),
                    row.getRestaurantLat(),
                    row.getRestaurantLng(),
                    row.getDeliveryLat(),
                    row.getDeliveryLng(),
                    row.getRiderLat(),
                    row.getRiderLng(),
                    true,
                    now
            );
            // Strictly rider assignment details only — NO status, NO status_rank, NO payment_status
            publisher.publishRiderAssigned(new TrackingRiderAssignedPayload(
                    row.getOrderId(),
                    DispatchStatus.ASSIGNED,
                    rider,
                    eta,
                    now
            ));
        } catch (Exception ex) {
            log.warn("Error handling AFTER_COMMIT OrderRiderAssignedEvent for order {}: {}",
                    event.orderId(), ex.getMessage());
        }
    }

    private OrderTrackingSnapshotRow readFreshSnapshot(UUID orderId) {
        return freshReadTx.execute(status -> orderRepository.findTrackingSnapshotById(orderId).orElse(null));
    }

    private RiderTrackingPayload buildRiderPayload(OrderTrackingSnapshotRow row, Instant now) {
        boolean online = Boolean.TRUE.equals(row.getRiderOnline());
        boolean stale = !online
                || row.getRiderLocationAt() == null
                || row.getRiderLocationAt().isBefore(now.minusMillis(dispatchProperties.resolvedRiderOfflineMillis()));
        LocationPayload location = (row.getRiderLat() != null && row.getRiderLng() != null)
                ? new LocationPayload(row.getRiderLat(), row.getRiderLng(), row.getRiderLocationAt(), stale)
                : null;
        return new RiderTrackingPayload(row.getRiderId(), online, location);
    }
}
