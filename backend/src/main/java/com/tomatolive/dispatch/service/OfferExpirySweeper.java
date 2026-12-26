package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Periodically expires PENDING delivery offers past their 30-second acceptance window,
 * releases reserved capacity once, and schedules the next dispatch round if all offers resolved.
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.worker-enabled", havingValue = "true", matchIfMissing = true)
public class OfferExpirySweeper {

    private static final Logger log = LoggerFactory.getLogger(OfferExpirySweeper.class);

    private final DeliveryOfferRepository deliveryOfferRepository;
    private final DispatchTransactionalService transactionalService;

    public OfferExpirySweeper(
            DeliveryOfferRepository deliveryOfferRepository,
            DispatchTransactionalService transactionalService
    ) {
        this.deliveryOfferRepository = deliveryOfferRepository;
        this.transactionalService = transactionalService;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.offer-expiry-sweep-ms:1000}")
    public void sweepExpiredOffers() {
        List<DeliveryOfferRepository.ExpiredOfferProjection> expired =
                deliveryOfferRepository.findExpiredPendingOffers(Instant.now());

        if (expired.isEmpty()) {
            return;
        }

        int count = 0;
        for (DeliveryOfferRepository.ExpiredOfferProjection offer : expired) {
            try {
                if (transactionalService.expireOffer(offer.getOfferId())) {
                    count += 1;
                }
            } catch (Exception ex) {
                log.warn("Error expiring offer {} for order {}: {}",
                        offer.getOfferId(), offer.getOrderId(), ex.getMessage());
            }
        }
        if (count > 0) {
            log.debug("Expired {} delivery offer(s)", count);
        }
    }
}
