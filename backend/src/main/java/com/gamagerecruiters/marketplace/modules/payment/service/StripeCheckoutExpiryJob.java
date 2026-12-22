package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.List;
import java.util.Objects;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;

/**
 * Coordinates bounded Checkout expiry scans with authoritative booking expiry.
 *
 * Disabled by default. Each candidate must independently satisfy the
 * reconciliation service's booking and financial eligibility checks.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(
        prefix = "app.payment.stripe.checkout-expiry",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = false)
public class StripeCheckoutExpiryJob {

    private static final Logger log =
            LoggerFactory.getLogger(StripeCheckoutExpiryJob.class);

    private static final int MAX_BATCH_SIZE = 100;

    private final PaymentRepository paymentRepository;
    private final StripePaymentReconciliationService reconciliationService;
    private final int batchSize;

    private Object lastPaymentId;

    public StripeCheckoutExpiryJob(
            PaymentRepository paymentRepository,
            StripePaymentReconciliationService reconciliationService,
            @Value("${app.payment.stripe.checkout-expiry.batch-size:25}")
            int batchSize,
            @Value("${app.payment.booking-confirmation.enabled:false}")
            boolean bookingConfirmationEnabled) {

        this.paymentRepository =
                Objects.requireNonNull(paymentRepository);

        this.reconciliationService =
                Objects.requireNonNull(reconciliationService);

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Checkout expiry requires booking reconciliation");
        }

        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Checkout expiry batch size must be between 1 and 100");
        }

        this.batchSize = batchSize;
    }

    /**
     * Processes one bounded batch per scheduled invocation.
     * The cursor advances even when an individual candidate fails.
     */
    @Scheduled(
            fixedDelayString =
                    "${app.payment.stripe.checkout-expiry.fixed-delay:PT1M}",
            initialDelayString =
                    "${app.payment.stripe.checkout-expiry.initial-delay:PT1M}")
    public synchronized void run() {

        PageRequest page = PageRequest.of(0, batchSize);

        List<Document> candidates = lastPaymentId == null
                ? paymentRepository.findCheckoutExpiryCandidates(page)
                : paymentRepository.findCheckoutExpiryCandidatesAfter(
                        lastPaymentId, page);

        Objects.requireNonNull(
                candidates, "Checkout expiry candidates are required");

        if (candidates.size() > batchSize) {
            throw new IllegalStateException(
                    "Checkout expiry candidate batch exceeds configured limit");
        }

        if (candidates.isEmpty()) {
            lastPaymentId = null;
            return;
        }

        int completed = 0;
        int unresolved = 0;

        for (Document candidate : candidates) {

            Object rawId = candidate == null
                    ? null : candidate.get("_id");

            String paymentId;

            if (rawId instanceof ObjectId objectId) {
                paymentId = objectId.toHexString();
            } else if (rawId instanceof String stringId
                    && !stringId.isBlank()
                    && !ObjectId.isValid(stringId)) {
                paymentId = stringId;
            } else {
                // Preserve progress without processing ambiguous identifiers.
                if (rawId != null) {
                    lastPaymentId = rawId;
                }

                log.warn("Invalid or ambiguous Checkout expiry candidate identifier");
                unresolved++;
                continue;
            }

            // Preserve the original BSON type for cursor comparisons.
            lastPaymentId = rawId;

            try {
                var result =
                        reconciliationService.expireCheckout(paymentId);

                if (result == null) {
                    throw new IllegalStateException(
                            "Checkout expiry result is required");
                }

                switch (result) {
                    case CHECKOUT_EXPIRED,
                            CHECKOUT_ALREADY_FINALIZED,
                            REFUND_SUCCEEDED,
                            CAPTURED,
                            ALREADY_CAPTURED -> completed++;

                    default -> unresolved++;
                }

            } catch (RuntimeException exception) {
                unresolved++;

                log.debug(
                        "Checkout expiry candidate was not finalized: paymentId={}",
                        paymentId, exception);
            }
        }

        if (candidates.size() < batchSize) {
            lastPaymentId = null;
        }

        log.info(
                "Checkout expiry batch finished: candidates={}, completed={}, unresolved={}",
                candidates.size(), completed, unresolved);
    }
}