package com.tomatolive.payment.repository;

import com.tomatolive.payment.domain.Payment;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    List<Payment> findByOrderIdOrderByAttemptNumberDesc(UUID orderId);

    Optional<Payment> findByOrderIdAndStatus(UUID orderId, PaymentRecordStatus status);

    @Query("SELECT COALESCE(MAX(p.attemptNumber), 0) FROM Payment p WHERE p.order.id = :orderId")
    int findMaxAttemptNumber(@Param("orderId") UUID orderId);
}
