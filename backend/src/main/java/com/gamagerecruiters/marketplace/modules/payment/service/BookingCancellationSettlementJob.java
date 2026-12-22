package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Processes unfinished cancellation settlements in bounded batches.
 *
 * Financial idempotency and processing claims are enforced
 * independently by the cancellation settlement workflow.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(prefix = "app.payment.cancellation-settlement", name = "enabled", havingValue = "true", matchIfMissing = false)
public class BookingCancellationSettlementJob {

    private static final Logger log = LoggerFactory.getLogger(
            BookingCancellationSettlementJob.class);

    private static final int MAX_BATCH_SIZE = 100;

    private static final Set<BookingCancellationSettlementStatus> RECOVERABLE_STATUSES = Set.of(
            BookingCancellationSettlementStatus.PENDING,
            BookingCancellationSettlementStatus.PROCESSING,
            BookingCancellationSettlementStatus.REFUND_PENDING,
            BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION);

    private final BookingCancellationSettlementRepository repository;
    private final BookingCancellationOrchestrator orchestrator;
    private final int batchSize;

    public BookingCancellationSettlementJob(
            BookingCancellationSettlementRepository repository,
            BookingCancellationOrchestrator orchestrator,
            @Value("${app.payment.cancellation-settlement.batch-size:25}") int batchSize) {

        this.repository = Objects.requireNonNull(repository);
        this.orchestrator = Objects.requireNonNull(orchestrator);

        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Cancellation settlement batch size must be between 1 and 100");
        }

        this.batchSize = batchSize;
    }

    /**
     * Processes recoverable settlements without allowing
     * an individual failure to interrupt the remaining batch.
     */
    @Scheduled(fixedDelayString = "${app.payment.cancellation-settlement.fixed-delay:PT1M}", initialDelayString = "${app.payment.cancellation-settlement.initial-delay:PT1M}")
    public synchronized void run() {

        List<BookingCancellationSettlement> candidates = Objects.requireNonNull(
                repository.findByStatusInOrderByUpdatedAtAscBookingIdAsc(
                        RECOVERABLE_STATUSES,
                        PageRequest.of(0, batchSize)),
                "Cancellation settlement candidates are required");

        if (candidates.size() > batchSize) {
            throw new IllegalStateException(
                    "Cancellation settlement batch exceeds configured limit");
        }

        if (candidates.isEmpty()) {
            return;
        }

        int completed = 0;
        int pending = 0;
        int reconciliation = 0;
        int skipped = 0;
        int failed = 0;

        for (BookingCancellationSettlement candidate : candidates) {

            if (candidate == null
                    || candidate.getBookingId() == null
                    || candidate.getBookingId().isBlank()
                    || !candidate.getBookingId().equals(
                            candidate.getBookingId().trim())
                    || candidate.getStatus() == null
                    || !RECOVERABLE_STATUSES.contains(
                            candidate.getStatus())) {

                failed++;

                log.warn("Invalid cancellation settlement candidate");

                continue;
            }

            String bookingId = candidate.getBookingId();

            try {

                var outcome = Objects.requireNonNull(
                        orchestrator.processSettlement(bookingId),
                        "Cancellation settlement outcome is required");

                switch (outcome) {

                    case COMPLETED -> completed++;

                    case REFUND_PENDING -> pending++;

                    case REQUIRES_RECONCILIATION ->
                        reconciliation++;

                    case SKIPPED -> skipped++;

                    case FAILED -> {

                        failed++;

                        log.error(
                                "Cancellation settlement requires attention: bookingId={}",
                                bookingId);
                    }
                }

            } catch (RuntimeException exception) {

                failed++;

                log.warn(
                        "Cancellation settlement processing failed: bookingId={}",
                        bookingId,
                        exception);
            }
        }

        log.info(
                "Cancellation settlement batch finished: "
                        + "candidates={}, completed={}, pending={}, "
                        + "reconciliation={}, skipped={}, failed={}",
                candidates.size(),
                completed,
                pending,
                reconciliation,
                skipped,
                failed);
    }
}