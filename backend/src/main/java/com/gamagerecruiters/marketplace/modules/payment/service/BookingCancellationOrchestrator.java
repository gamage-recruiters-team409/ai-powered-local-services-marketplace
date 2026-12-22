package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.Objects;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingResult;

/**
 * Coordinates durable paid cancellation settlement processing.
 *
 * External refunds and ledger operations retain their independent
 * transaction boundaries and stable idempotency keys.
 */
@Service
public class BookingCancellationOrchestrator {

    private final BookingCancellationSettlementRepository repository;
    private final BookingCancellationClaimService claimService;
    private final BookingCancellationRefundProcessor refundProcessor;
    private final ProviderPenaltyAssessmentService penaltyAssessmentService;
    private final BookingCancellationEarningsService cancellationEarningsService;

    public BookingCancellationOrchestrator(
            BookingCancellationSettlementRepository repository,
            BookingCancellationClaimService claimService,
            BookingCancellationRefundProcessor refundProcessor,
            ProviderPenaltyAssessmentService penaltyAssessmentService,
            BookingCancellationEarningsService cancellationEarningsService) {

        this.repository = Objects.requireNonNull(repository);
        this.claimService = Objects.requireNonNull(claimService);
        this.refundProcessor = Objects.requireNonNull(refundProcessor);
        this.penaltyAssessmentService = Objects.requireNonNull(penaltyAssessmentService);
        this.cancellationEarningsService = Objects.requireNonNull(cancellationEarningsService);
    }

    /**
     * Processes one settlement from the trusted background workflow.
     *
     * An unavailable claim is skipped. Financial operations are
     * recoverable through their original idempotency keys.
     */
    public ProcessingOutcome processSettlement(String bookingId) {

        requireBackgroundContext();

        var claim = claimService.claim(bookingId);

        if (claim.isEmpty()) {
            return ProcessingOutcome.SKIPPED;
        }

        BookingCancellationSettlement settlement = claim.get();

        RefundProcessingResult refundResult = Objects.requireNonNull(
                refundProcessor.processRefund(settlement),
                "Refund processing result is required");

        return switch (refundResult.status()) {

            case PENDING -> {

                settlement.markRefundPending(
                        refundResult.refundOperationId(),
                        Instant.now());

                yield persistOutcome(
                        settlement,
                        ProcessingOutcome.REFUND_PENDING);
            }

            case REQUIRES_RECONCILIATION -> {

                settlement.markRequiresReconciliation(
                        refundResult.refundOperationId(),
                        Instant.now());

                yield persistOutcome(
                        settlement,
                        ProcessingOutcome.REQUIRES_RECONCILIATION);
            }

            case FAILED -> {

                settlement.markFailed(
                        refundResult.refundOperationId(),
                        Instant.now());

                yield persistOutcome(
                        settlement,
                        ProcessingOutcome.FAILED);
            }

            case SUCCEEDED, NOT_REQUIRED ->
                finalizeSettlement(settlement, refundResult);
        };
    }

    private ProcessingOutcome finalizeSettlement(
            BookingCancellationSettlement settlement,
            RefundProcessingResult refundResult) {

        boolean refundRequired = settlement.getRefundAmount().signum() > 0;

        boolean refundSucceeded = refundResult
                .status() == BookingCancellationRefundProcessor.RefundProcessingStatus.SUCCEEDED;

        if (refundRequired != refundSucceeded) {
            throw new IllegalStateException(
                    "Refund outcome conflicts with settlement policy");
        }

        // Recognize retained earnings only after the refund outcome is resolved.
        if (settlement.getCapturedAmount()
                .subtract(settlement.getRefundAmount())
                .signum() > 0) {

            cancellationEarningsService.recognizeRetainedEarnings(
                    settlement.getBookingId());
        }

        if (settlement.getPenaltyAmount().signum() > 0) {

            var assessment = penaltyAssessmentService.assessPenalty(
                    settlement.getBookingId());

            if (assessment.isEmpty()) {
                throw new IllegalStateException(
                        "Required provider penalty was not assessed");
            }
        }

        settlement.markCompleted(
                refundResult.refundOperationId(),
                Instant.now());

        return persistOutcome(
                settlement,
                ProcessingOutcome.COMPLETED);
    }

    private ProcessingOutcome persistOutcome(
            BookingCancellationSettlement settlement,
            ProcessingOutcome outcome) {

        try {

            Objects.requireNonNull(
                    repository.save(settlement),
                    "Persisted settlement outcome is required");

            return outcome;

        } catch (OptimisticLockingFailureException exception) {

            // A newer worker owns the settlement version.
            // Previously committed financial operations remain
            // recoverable through their stable idempotency keys.
            return ProcessingOutcome.SKIPPED;
        }
    }

    private static void requireBackgroundContext() {

        if (RequestContextHolder.getRequestAttributes() != null
                || SecurityContextHolder.getContext()
                        .getAuthentication() != null) {

            throw new IllegalStateException(
                    "Cancellation processing requires an internal background context");
        }

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Cancellation processing requires no active transaction");
        }
    }

    public enum ProcessingOutcome {

        SKIPPED,

        REFUND_PENDING,

        REQUIRES_RECONCILIATION,

        COMPLETED,

        FAILED
    }
}