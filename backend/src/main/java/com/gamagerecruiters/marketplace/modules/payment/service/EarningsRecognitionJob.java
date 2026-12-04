package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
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

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;

/**
 * Recovers initial provider earnings recognition for payments
 * associated with verified completed bookings.
 *
 * Uses bounded cursor-based scanning and delegates financial
 * persistence to the existing atomic recognition workflow.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(prefix = "app.payment.earnings-recognition", name = "enabled", havingValue = "true", matchIfMissing = false)
public class EarningsRecognitionJob {

    private static final Logger log = LoggerFactory.getLogger(EarningsRecognitionJob.class);

    private static final int MAX_BATCH_SIZE = 100;

    private final PaymentRepository paymentRepository;
    private final PaymentPersistenceService paymentPersistenceService;
    private final BookingFacade bookingFacade;
    private final CompletionLookup completionLookup;
    private final EarningsLifecycleService earningsLifecycleService;
    private final int batchSize;

    private Object lastPaymentId;

    private final PaymentCaptureEvidenceResolver captureEvidenceResolver;

    public EarningsRecognitionJob(
            PaymentCaptureEvidenceResolver captureEvidenceResolver,
            PaymentRepository paymentRepository,
            PaymentPersistenceService paymentPersistenceService,
            BookingFacade bookingFacade,
            CompletionLookup completionLookup,
            EarningsLifecycleService earningsLifecycleService,
            @Value("${app.payment.earnings-recognition.batch-size:25}") int batchSize) {

        this.paymentRepository = Objects.requireNonNull(paymentRepository);

        this.captureEvidenceResolver = Objects.requireNonNull(captureEvidenceResolver);
        this.paymentPersistenceService = Objects.requireNonNull(paymentPersistenceService);

        this.bookingFacade = Objects.requireNonNull(bookingFacade);

        this.completionLookup = Objects.requireNonNull(completionLookup);

        this.earningsLifecycleService = Objects.requireNonNull(earningsLifecycleService);

        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Earnings recognition batch size must be between 1 and 100");
        }

        this.batchSize = batchSize;
    }

    /**
     * Processes one bounded batch and advances the cursor even
     * when individual payments are not yet eligible.
     */
    @Scheduled(fixedDelayString = "${app.payment.earnings-recognition.fixed-delay:PT1M}", initialDelayString = "${app.payment.earnings-recognition.initial-delay:PT1M}")
    public synchronized void run() {

        PageRequest page = PageRequest.of(0, batchSize);

        List<Document> candidates = lastPaymentId == null
                ? paymentRepository.findEarningsRecognitionCandidates(page)
                : paymentRepository.findEarningsRecognitionCandidatesAfter(
                        lastPaymentId, page);

        Objects.requireNonNull(
                candidates, "Earnings recognition candidates are required");

        if (candidates.size() > batchSize) {
            throw new IllegalStateException(
                    "Earnings recognition batch exceeds configured limit");
        }

        if (candidates.isEmpty()) {
            lastPaymentId = null;
            return;
        }

        int recognized = 0;
        int skipped = 0;
        int failed = 0;

        for (Document candidate : candidates) {

            Object rawId = candidate == null
                    ? null
                    : candidate.get("_id");

            if (rawId != null) {
                lastPaymentId = rawId;
            }

            String paymentId = resolvePaymentId(rawId);

            if (paymentId == null) {
                failed++;
                log.warn("Invalid or ambiguous earnings recognition candidate ID");
                continue;
            }

            try {

                if (recognizeIfEligible(paymentId)) {
                    recognized++;
                } else {
                    skipped++;
                }

            } catch (RuntimeException exception) {

                failed++;

                log.warn(
                        "Earnings recognition failed: paymentId={}",
                        paymentId,
                        exception);
            }
        }

        if (candidates.size() < batchSize) {
            lastPaymentId = null;
        }

        log.info(
                "Earnings recognition batch finished: candidates={}, recognized={}, skipped={}, failed={}",
                candidates.size(),
                recognized,
                skipped,
                failed);
    }

    private boolean recognizeIfEligible(String paymentId) {

        Payment payment = paymentPersistenceService
                .findPaymentById(paymentId)
                .orElse(null);

        if (payment == null) {
            return false;
        }

        if (!paymentId.equals(payment.getId())) {
            throw new IllegalStateException(
                    "Payment candidate identity mismatch");
        }

        if (payment.getStatus() != PaymentStatus.CAPTURED
                && payment.getStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
            return false;
        }

        if (payment.getRefundReservationToken() != null
                || payment.getCheckoutReservationToken() != null) {
            return false;
        }

        Instant now = Instant.now();

        if (payment.getPaidAt() == null
                || payment.getPaidAt().isAfter(now)
                || (payment.getRecurringSeriesPaymentId() == null
                    && (payment.getGatewayPaymentIntentId() == null
                        || payment.getGatewayPaymentIntentId().isBlank()))) {

            throw new IllegalStateException(
                    "Verified payment capture evidence is required");
        }

        if (payment.getRecurringSeriesPaymentId() != null) {
            captureEvidenceResolver.resolvePaymentIntent(payment);
        }

        String bookingId = payment.getBookingId();

        if (bookingId == null || bookingId.isBlank()) {
            throw new IllegalStateException(
                    "Payment booking ID is required");
        }

        var participants = bookingFacade
                .getBookingParticipants(bookingId);

        if (participants == null
                || !bookingId.equals(participants.bookingId())
                || payment.getCustomerId() == null
                || !payment.getCustomerId().equals(
                        participants.customerId())) {

            throw new IllegalStateException(
                    "Payment booking ownership mismatch");
        }

        // Cancellation and dispute settlements use separate workflows.
        if (participants.status() != BookingStatus.COMPLETED) {
            return false;
        }

        var confirmedAt = Objects.requireNonNull(
                completionLookup.findConfirmedAt(bookingId),
                "Completion lookup result is required");

        if (confirmedAt.isEmpty()) {
            return false;
        }

        if (confirmedAt.get().isAfter(now)
                || confirmedAt.get().isBefore(payment.getPaidAt())) {

            throw new IllegalStateException(
                    "Invalid service completion timestamp");
        }

        Objects.requireNonNull(
                earningsLifecycleService.recordPendingEarnings(paymentId),
                "Committed earnings recognition event is required");

        return true;
    }

    private static String resolvePaymentId(Object rawId) {

        if (rawId instanceof ObjectId objectId) {
            return objectId.toHexString();
        }

        if (rawId instanceof String stringId
                && !stringId.isBlank()
                && !ObjectId.isValid(stringId)) {

            return stringId;
        }

        return null;
    }
}