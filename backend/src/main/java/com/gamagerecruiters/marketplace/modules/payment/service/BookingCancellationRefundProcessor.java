package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;

/**
 * Executes or recovers the refund associated with a paid
 * booking cancellation settlement.
 *
 * Existing refund reservations, gateway idempotency and
 * reconciliation mechanisms remain authoritative.
 */
@Service
public class BookingCancellationRefundProcessor {

    private final RefundOperationRepository refundRepository;

    private final RefundExecutionService refundExecutionService;

    private final PaymentPersistenceService paymentPersistenceService;

    private final PaymentCaptureEvidenceResolver captureEvidenceResolver;

    public BookingCancellationRefundProcessor(
            PaymentCaptureEvidenceResolver captureEvidenceResolver,
            RefundOperationRepository refundRepository,
            RefundExecutionService refundExecutionService,
            PaymentPersistenceService paymentPersistenceService) {

        this.refundRepository = Objects.requireNonNull(refundRepository);

        this.refundExecutionService = Objects.requireNonNull(refundExecutionService);

        this.captureEvidenceResolver = Objects.requireNonNull(captureEvidenceResolver);
        this.paymentPersistenceService = Objects.requireNonNull(paymentPersistenceService);
    }

    /**
     * Processes the cancellation refund using a stable operation key.
     *
     * A successful result requires verified persisted payment
     * and refund operation evidence.
     */
    public RefundProcessingResult processRefund(
            BookingCancellationSettlement settlement) {

        Objects.requireNonNull(
                settlement, "Cancellation settlement is required");

        settlement.validateFinancialSnapshot();

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Cancellation refund requires no active transaction");
        }

        Payment payment = loadPayment(settlement);

        String refundKey = "cancellation-refund:" + settlement.getBookingId();

        RefundOperation existing = refundRepository
                .findByIdempotencyKey(refundKey)
                .orElse(null);

        if (settlement.getRefundAmount().signum() == 0) {

            if (existing != null) {

                throw new IllegalStateException(
                        "Zero-refund settlement has an unexpected refund operation");
            }

            requireUnrefundedCapturedPayment(payment);

            return new RefundProcessingResult(
                    RefundProcessingStatus.NOT_REQUIRED,
                    null);
        }

        if (existing != null) {

            validateRefundIdentity(
                    settlement, payment, existing, refundKey);

            if (existing.getStatus() != RefundOperation.RefundStatus.PENDING) {

                return resolveResult(settlement, existing);
            }

        } else {

            requireUnrefundedCapturedPayment(payment);
        }

        // The existing execution service owns refund reservation,
        // gateway communication and atomic financial finalization.
        refundExecutionService.executeRefund(
                settlement.getPaymentId(),
                refundKey,
                settlement.getRefundAmount());

        RefundOperation persisted = refundRepository
                .findByIdempotencyKey(refundKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation refund operation was not persisted"));

        Payment currentPayment = loadPayment(settlement);

        validateRefundIdentity(
                settlement,
                currentPayment,
                persisted,
                refundKey);

        return resolveResult(settlement, persisted);
    }

    private RefundProcessingResult resolveResult(
            BookingCancellationSettlement settlement,
            RefundOperation operation) {

        if (operation.getStatus() == null) {

            throw new IllegalStateException(
                    "Cancellation refund status is missing");
        }

        return switch (operation.getStatus()) {

            case SUCCEEDED -> {

                verifySuccessfulRefund(settlement, operation);

                yield new RefundProcessingResult(
                        RefundProcessingStatus.SUCCEEDED,
                        operation.getId());
            }

            case PENDING, PROCESSING ->
                new RefundProcessingResult(
                        RefundProcessingStatus.PENDING,
                        operation.getId());

            case REQUIRES_RECONCILIATION ->
                new RefundProcessingResult(
                        RefundProcessingStatus.REQUIRES_RECONCILIATION,
                        operation.getId());

            case FAILED ->
                new RefundProcessingResult(
                        RefundProcessingStatus.FAILED,
                        operation.getId());
        };
    }

    private Payment loadPayment(
            BookingCancellationSettlement settlement) {

        Payment payment = paymentPersistenceService
                .findPaymentById(settlement.getPaymentId())
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation payment does not exist"));

        if (!Objects.equals(
                settlement.getPaymentId(), payment.getId())

                || !Objects.equals(
                        settlement.getBookingId(), payment.getBookingId())

                || !Objects.equals(
                        settlement.getCustomerId(), payment.getCustomerId())

                || !Objects.equals(
                        settlement.getCurrency(), payment.getCurrency())

                || !sameMoney(
                        settlement.getCapturedAmount(), payment.getAmount())

                || !sameMoney(
                        settlement.getOriginalCommissionAmount(),
                        payment.getCommissionAmount())) {

            throw new IllegalStateException(
                    "Cancellation payment snapshot mismatch");
        }

        if (payment.getPaidAt() == null
                || (payment.getRecurringSeriesPaymentId() == null
                    && (payment.getGatewayPaymentIntentId() == null
                        || payment.getGatewayPaymentIntentId().isBlank()))) {

            throw new IllegalStateException(
                    "Verified payment capture evidence is required");
        }

        if (payment.getRecurringSeriesPaymentId() != null) {
            captureEvidenceResolver.resolvePaymentIntent(payment);
        }

        return payment;
    }

    private void requireUnrefundedCapturedPayment(Payment payment) {

        BigDecimal refunded = payment.getRefundedAmount();

        if (payment.getStatus() != PaymentStatus.CAPTURED
                || (refunded != null && refunded.signum() != 0)
                || payment.getRefundReservationToken() != null
                || payment.getCheckoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Cancellation requires an unreserved captured payment");
        }
    }

    private void validateRefundIdentity(
            BookingCancellationSettlement settlement,
            Payment payment,
            RefundOperation operation,
            String refundKey) {

        if (operation.getId() == null
                || operation.getId().isBlank()

                || !Objects.equals(
                        refundKey, operation.getIdempotencyKey())

                || !Objects.equals(
                        settlement.getPaymentId(), operation.getPaymentId())

                || !Objects.equals(
                        settlement.getBookingId(), operation.getBookingId())

                || !Objects.equals(
                        settlement.getCurrency(), operation.getCurrency())

                || !Objects.equals(
                        payment.getRecurringSeriesPaymentId() == null
                                ? payment.getGatewayPaymentIntentId()
                                : captureEvidenceResolver.resolvePaymentIntent(payment),
                        operation.getGatewayPaymentReference())

                || !sameMoney(
                        settlement.getRefundAmount(), operation.getAmount())

                || operation.getDisputeId() != null

                || operation.getReservation() == null

                || !Objects.equals(
                        settlement.getProviderId(),
                        operation.getReservation().providerId())) {

            throw new IllegalStateException(
                    "Cancellation refund operation identity mismatch");
        }

        if (settlement.getRefundOperationId() != null
                && !Objects.equals(
                        settlement.getRefundOperationId(),
                        operation.getId())) {

            throw new IllegalStateException(
                    "Cancellation refund operation reference changed");
        }
    }

    private void verifySuccessfulRefund(
            BookingCancellationSettlement settlement,
            RefundOperation operation) {

        if (operation.getCompletedAt() == null
                || operation.getGatewayRefundReference() == null
                || operation.getGatewayRefundReference().isBlank()) {

            throw new IllegalStateException(
                    "Successful refund evidence is missing");
        }

        Payment payment = loadPayment(settlement);

        PaymentStatus expectedStatus = settlement.getRefundAmount().compareTo(
                settlement.getCapturedAmount()) == 0

                        ? PaymentStatus.REFUNDED
                        : PaymentStatus.PARTIALLY_REFUNDED;

        if (payment.getStatus() != expectedStatus

                || !sameMoney(
                        settlement.getRefundAmount(),
                        payment.getRefundedAmount())

                || payment.getRefundReservationToken() != null

                || payment.getCheckoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Persisted payment does not confirm cancellation refund");
        }
    }

    private static boolean sameMoney(
            BigDecimal expected,
            BigDecimal actual) {

        return expected != null
                && actual != null
                && expected.compareTo(actual) == 0;
    }

    public enum RefundProcessingStatus {

        NOT_REQUIRED,

        PENDING,

        SUCCEEDED,

        REQUIRES_RECONCILIATION,

        FAILED
    }

    public record RefundProcessingResult(
            RefundProcessingStatus status,
            String refundOperationId) {

        public RefundProcessingResult {

            Objects.requireNonNull(
                    status, "Refund processing status is required");

            if (status == RefundProcessingStatus.NOT_REQUIRED) {

                if (refundOperationId != null) {

                    throw new IllegalArgumentException(
                            "Unexpected refund operation ID");
                }

            } else if (refundOperationId == null
                    || refundOperationId.isBlank()) {

                throw new IllegalArgumentException(
                        "Refund operation ID is required");
            }
        }
    }
}