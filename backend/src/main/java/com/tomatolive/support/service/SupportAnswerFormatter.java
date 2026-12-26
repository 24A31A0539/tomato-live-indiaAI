package com.tomatolive.support.service;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.support.api.dto.CustomerDelayView;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.tracking.api.dto.EtaPayload;
import org.springframework.stereotype.Component;

/**
 * Deterministic customer-safe answer formatter backed strictly by verified backend evidence.
 * Used in MOCK mode, FALLBACK_LOCAL mode, and whenever LLM wording fails validation.
 */
@Component
public class SupportAnswerFormatter {

    public String formatStatusAnswer(SupportOrderSnapshot s) {
        StringBuilder sb = new StringBuilder();
        sb.append("Your order is currently ").append(s.status().name());

        if (s.status() == OrderStatus.PLACED) {
            if (s.paymentStatus() == PaymentStatus.PENDING) {
                sb.append(" and payment is still pending.");
            } else if (s.paymentStatus() == PaymentStatus.FAILED) {
                sb.append(" and your latest payment attempt failed.");
            } else {
                sb.append(" and paid, waiting for the restaurant to accept it.");
            }
        } else if (s.status() == OrderStatus.ACCEPTED) {
            sb.append(" and is being prepared by the restaurant.");
        } else if (s.status() == OrderStatus.READY) {
            if (s.rider().assigned()) {
                sb.append(" and a rider has been assigned for pickup.");
            } else {
                sb.append(" and we are assigning an available delivery rider.");
            }
        } else if (s.status() == OrderStatus.PICKED_UP) {
            sb.append(" and on the way to your delivery location.");
        } else if (s.status() == OrderStatus.DELIVERED) {
            sb.append(". We hope you enjoyed your meal!");
            return sb.toString();
        } else if (s.status() == OrderStatus.CANCELLED) {
            if (s.paymentStatus() == PaymentStatus.PAID) {
                sb.append(". Payment was captured (PAID); no automated refund has been issued and manual refund review is required.");
            } else {
                sb.append(". No captured payment exists, so no refund is required.");
            }
            return sb.toString();
        }

        if (s.rider().assigned()) {
            if (s.rider().locationFresh()) {
                sb.append(" Tracking shows a recent location update from your rider.");
            } else {
                sb.append(" We do not have a recent live location update from the rider right now.");
            }
        }

        EtaPayload eta = s.eta();
        if (eta != null && !s.status().isTerminal()) {
            sb.append(" Estimated arrival is about ").append(eta.minutes())
                    .append(eta.minutes() == 1 ? " minute" : " minutes")
                    .append(" (straight-line estimate).");
        } else if (!s.status().isTerminal()) {
            sb.append(" An ETA is not currently available from the tracking data.");
        }

        return sb.toString();
    }

    public String formatDelayAnswer(SupportOrderSnapshot s, CustomerDelayView delay) {
        StringBuilder sb = new StringBuilder();
        sb.append(formatStatusAnswer(s));
        if (delay != null) {
            sb.append(" ").append(delay.summary());
        }
        return sb.toString();
    }
}
