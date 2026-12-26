package com.tomatolive.identity.service;

import com.tomatolive.identity.event.VerificationEmailRequestedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class VerificationEmailListener {

    private static final Logger log = LoggerFactory.getLogger(VerificationEmailListener.class);

    private final EmailVerificationSender sender;

    public VerificationEmailListener(EmailVerificationSender sender) {
        this.sender = sender;
    }

    @Async("emailVerificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onVerificationEmailRequested(VerificationEmailRequestedEvent event) {
        try {
            sender.sendVerificationEmail(
                    event.userId(),
                    event.email(),
                    event.fullName(),
                    event.otp(),
                    event.expiresAt()
            );
        } catch (RuntimeException ex) {
            log.error("event=VERIFICATION_EMAIL_LISTENER_FAILED user_id={} error_type={}",
                    event.userId(), ex.getClass().getSimpleName());
        }
    }
}
