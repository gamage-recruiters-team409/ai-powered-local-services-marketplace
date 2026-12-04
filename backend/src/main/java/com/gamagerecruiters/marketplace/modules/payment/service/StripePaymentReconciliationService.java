package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.Objects;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession;

/**
 * Coordinates independent verification and local reconciliation of
 * previously submitted Stripe Checkout payments.
 *
 * Gateway retrieval runs outside the database transaction.
 * This internal workflow never creates another Checkout Session,
 * fabricates webhook events or submits refunds without a committed
 * and independently verified financial reservation.
 */
@Service
public class StripePaymentReconciliationService {

    private final PaymentPersistenceService persistenceService;
    private final PaymentCheckoutGateway checkoutGateway;
    private final StripePaymentReconciliationTransactionService transactionService;
    private final RefundTransactionService refundTransactionService;
    private final RefundExecutionService refundExecutionService;
    private final boolean bookingConfirmationEnabled;

    public StripePaymentReconciliationService(
            PaymentPersistenceService persistenceService,
            PaymentCheckoutGateway checkoutGateway,
            StripePaymentReconciliationTransactionService transactionService,
            RefundTransactionService refundTransactionService,
            RefundExecutionService refundExecutionService,
            @Value("${app.payment.booking-confirmation.enabled:false}")
            boolean bookingConfirmationEnabled) {

        this.persistenceService =
                Objects.requireNonNull(persistenceService);

        this.checkoutGateway =
                Objects.requireNonNull(checkoutGateway);

        this.transactionService =
                Objects.requireNonNull(transactionService);

        this.refundTransactionService = Objects.requireNonNull(refundTransactionService);
        this.refundExecutionService = Objects.requireNonNull(refundExecutionService);

        this.bookingConfirmationEnabled = bookingConfirmationEnabled;
    }

    /**
     * Describes the result of a single reconciliation attempt.
     */
    public enum ReconciliationResult {
        CAPTURED,
        ALREADY_CAPTURED,
        REFUND_RESERVED,
        REFUND_IN_PROGRESS,
        REFUND_SUCCEEDED,
        REFUND_FAILED,
        REFUND_REQUIRES_RECONCILIATION,
        PAYMENT_NOT_VERIFIED,
        CHECKOUT_EXPIRED,
        CHECKOUT_ALREADY_FINALIZED,
        CHECKOUT_PAYMENT_PENDING
    }

    /**
     * Independently verifies an attached Stripe payment and attempts
     * atomic local capture and booking confirmation.
     *
     * Uncertain gateway results and transaction failures must not be
     * interpreted as authorization to refund or create another session.
     *
     * @param paymentId persisted payment identifier
     * @return outcome of the reconciliation attempt
     */
    public ReconciliationResult reconcilePayment(String paymentId) {

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "Payment ID is required");
        }

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Payment reconciliation must run outside a database transaction");
        }

        String validatedPaymentId = paymentId.trim();
        if (validatedPaymentId.startsWith("wp07-series-")) {
            return reconcileSeries(validatedPaymentId);
        }

        Payment payment = persistenceService
                .findPaymentById(validatedPaymentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found for reconciliation"));

        // Resume only the existing expired-payment refund reservation.
        // Do not repeat payment capture or create another refund operation.
        if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {

            if (!validatedPaymentId.equals(payment.getId())
                    || !("expired-payment-refund:" + validatedPaymentId)
                            .equals(payment.getRefundReservationToken())) {

                throw new IllegalStateException(
                        "Payment has no eligible expired refund reservation");
            }

            RefundOperation operation =
                    transactionService.recoverExpiredPaymentRefund(
                            validatedPaymentId);

            return executeExpiredRefund(
                    validatedPaymentId, operation);
        }

        validatePayment(payment, validatedPaymentId);

        Optional<VerifiedCheckoutPayment> verified =
                checkoutGateway.retrieveVerifiedPayment(
                        payment.getGatewayRef(),
                        payment.getId(),
                        payment.getAmount(),
                        payment.getCurrency());

        if (verified == null) {
            throw new IllegalStateException(
                    "Gateway returned an invalid verification result");
        }

        if (verified.isEmpty()) {
            return ReconciliationResult.PAYMENT_NOT_VERIFIED;
        }

        VerifiedCheckoutPayment verifiedPayment = verified.get();

        validateGatewayResult(payment, verifiedPayment);

        try {
            boolean captured =
                    transactionService.finalizeVerifiedPayment(
                            verifiedPayment);

            return captured
                    ? ReconciliationResult.CAPTURED
                    : ReconciliationResult.ALREADY_CAPTURED;

        } catch (StripePaymentReconciliationTransactionService
                .BookingConfirmationRejectedException exception) {

            // Revalidate the terminal booking state before reserving funds.
            // The failed confirmation transaction has already rolled back.
            RefundOperation operation =
                    transactionService.reserveExpiredPaymentRefund(
                            verifiedPayment,
                            refundTransactionService);

            return executeExpiredRefund(
                    validatedPaymentId, operation);
        }
    }

    /**
     * Validates the persisted payment before contacting the gateway.
     */
    private ReconciliationResult reconcileSeries(String paymentId) {
        RecurringSeriesPayment series = transactionService.loadRecurringSeries(paymentId);
        if (series == null || !paymentId.equals(series.id())
                || (series.status() != RecurringSeriesPayment.Status.INITIATED
                    && series.status() != RecurringSeriesPayment.Status.CAPTURED)
                || series.gatewayRef() == null || !series.gatewayRef().startsWith("cs_")
                || series.checkoutReservationToken() != null) {
            throw new IllegalStateException("Recurring series is not eligible for reconciliation");
        }
        Optional<VerifiedCheckoutPayment> result = checkoutGateway.retrieveVerifiedPayment(
                series.gatewayRef(), series.id(), series.totalAmount(), series.currency());
        if (result.isEmpty()) {
            return ReconciliationResult.PAYMENT_NOT_VERIFIED;
        }
        VerifiedCheckoutPayment verified = result.get();
        if (!series.id().equals(verified.paymentId())
                || !series.gatewayRef().equals(verified.sessionId())
                || verified.amount() == null
                || series.totalAmount().compareTo(verified.amount()) != 0
                || !series.currency().equals(verified.currency())) {
            throw new IllegalStateException("Recurring gateway verification mismatch");
        }
        if (series.status() == RecurringSeriesPayment.Status.CAPTURED) {
            if (!Objects.equals(series.gatewayPaymentIntentId(), verified.paymentIntentId())) {
                throw new IllegalStateException("Recurring PaymentIntent mismatch");
            }
            var existing = transactionService.loadRecurringExpiredRefunds(series);
            if (!existing.isEmpty()) {
                return executeRecurringExpiredRefunds(existing);
            }
        }
        try {
            boolean captured = transactionService.finalizeVerifiedPayment(verified);
            var settled = transactionService.loadRecurringSeries(paymentId);
            if (settled == null
                    || settled.status() != RecurringSeriesPayment.Status.CAPTURED) {
                throw new IllegalStateException("Recurring capture could not be verified");
            }
            var reserved = transactionService.loadRecurringExpiredRefunds(settled);
            if (!reserved.isEmpty()) {
                return executeRecurringExpiredRefunds(reserved);
            }
            return captured
                    ? ReconciliationResult.CAPTURED
                    : ReconciliationResult.ALREADY_CAPTURED;
        } catch (StripePaymentReconciliationTransactionService.BookingConfirmationRejectedException ex) {
            return executeRecurringExpiredRefunds(transactionService.reserveRecurringExpiredRefunds(
                    verified, refundTransactionService));
        }
    }

    void resumeCommittedRecurringRefunds(String paymentId) {
        requireCheckoutExpiryOutsideTransaction();

        var parent = transactionService.loadRecurringSeries(paymentId);

        if (parent == null
                || parent.status() != RecurringSeriesPayment.Status.CAPTURED) {
            throw new IllegalStateException(
                    "Missing committed recurring capture");
        }

        var operations =
                transactionService.loadRecurringExpiredRefunds(parent);

        if (!operations.isEmpty()) {
            executeRecurringExpiredRefunds(operations);
        }
    }

    private ReconciliationResult executeRecurringExpiredRefunds(java.util.List<RefundOperation> operations) {
        requireCheckoutExpiryOutsideTransaction();
        if (operations == null || operations.isEmpty()) {
            throw new IllegalStateException("Missing recurring refund reservations");
        }
        ReconciliationResult outcome = ReconciliationResult.REFUND_SUCCEEDED;
        for (var operation : operations) {
            ReconciliationResult result = switch (operation.getStatus()) {
                case PENDING -> executeExpiredRefund(operation.getPaymentId(), operation);
                case PROCESSING -> ReconciliationResult.REFUND_IN_PROGRESS;
                case SUCCEEDED -> ReconciliationResult.REFUND_SUCCEEDED;
                case FAILED -> ReconciliationResult.REFUND_FAILED;
                case REQUIRES_RECONCILIATION -> ReconciliationResult.REFUND_REQUIRES_RECONCILIATION;
            };
            if (result == ReconciliationResult.REFUND_REQUIRES_RECONCILIATION
                    || (outcome != ReconciliationResult.REFUND_REQUIRES_RECONCILIATION
                        && result != ReconciliationResult.REFUND_SUCCEEDED)) {
                outcome = result;
            }
        }
        return outcome;
    }

    private static void validatePayment(
            Payment payment,
            String expectedPaymentId) {

        if (!expectedPaymentId.equals(payment.getId())
                || payment.getBookingId() == null
                || payment.getBookingId().isBlank()
                || payment.getCustomerId() == null
                || payment.getCustomerId().isBlank()
                || payment.getGatewayRef() == null
                || !payment.getGatewayRef().startsWith("cs_")
                || payment.getAmount() == null
                || payment.getAmount().signum() <= 0
                || payment.getCurrency() == null
                || payment.getCurrency().isBlank()
                || payment.getRefundedAmount() == null
                || payment.getRefundedAmount().signum() != 0) {

            throw new IllegalStateException(
                    "Invalid persisted reconciliation payment");
        }

        if (payment.getStatus() != PaymentStatus.INITIATED
                && payment.getStatus() != PaymentStatus.CAPTURED) {

            throw new IllegalStateException(
                    "Payment status is not eligible for reconciliation");
        }

        if (payment.getCheckoutReservationToken() != null
                || payment.getCheckoutReservedAt() != null
                || payment.getCheckoutSubmissionStarted() != null
                || payment.getRefundReservationToken() != null
                || payment.getRefundReservedAt() != null) {

            throw new IllegalStateException(
                    "Payment has an unresolved financial reservation");
        }

        if (payment.getStatus() == PaymentStatus.CAPTURED
                && (payment.getGatewayPaymentIntentId() == null
                    || payment.getGatewayPaymentIntentId().isBlank()
                    || payment.getPaidAt() == null)) {

            throw new IllegalStateException(
                    "Captured payment has incomplete verification details");
        }

        if (payment.getStatus() == PaymentStatus.INITIATED
                && payment.getPaidAt() != null) {

            throw new IllegalStateException(
                    "Initiated payment has inconsistent capture details");
        }
    }

    /**
     * Ensures that the gateway result belongs to the requested payment.
     */
    private static void validateGatewayResult(
            Payment payment,
            VerifiedCheckoutPayment verified) {

        if (!payment.getId().equals(verified.paymentId())
                || !payment.getGatewayRef().equals(verified.sessionId())
                || verified.amount() == null
                || payment.getAmount().compareTo(verified.amount()) != 0
                || !payment.getCurrency().equalsIgnoreCase(verified.currency())
                || verified.paymentIntentId() == null
                || !verified.paymentIntentId().matches("pi_[A-Za-z0-9]+")) {

            throw new IllegalStateException(
                    "Gateway verification does not match the persisted payment");
        }

        String storedIntent = payment.getGatewayPaymentIntentId();

        if (storedIntent != null
                && !storedIntent.equals(verified.paymentIntentId())) {

            throw new IllegalStateException(
                    "Gateway PaymentIntent does not match the persisted payment");
        }
    }

    /**
     * Executes an existing committed expired-payment refund reservation
     * outside the reservation transaction.
     */
    private ReconciliationResult executeExpiredRefund(
            String paymentId,
            RefundOperation operation) {

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Refund execution requires a committed reservation");
        }

        if (operation == null
                || operation.getId() == null
                || operation.getId().isBlank()
                || !paymentId.equals(operation.getPaymentId())
                || !("expired-payment-refund:" + paymentId)
                        .equals(operation.getIdempotencyKey())
                || operation.getStatus()
                        != RefundOperation.RefundStatus.PENDING) {

            throw new IllegalStateException(
                    "Invalid expired refund execution reservation");
        }

        RefundOperation result =
                refundExecutionService.executeReservedRefund(
                        operation.getId());

        if (result == null
                || !operation.getId().equals(result.getId())
                || !paymentId.equals(result.getPaymentId())
                || !operation.getIdempotencyKey()
                        .equals(result.getIdempotencyKey())
                || result.getStatus() == null) {

            throw new IllegalStateException(
                    "Invalid expired refund execution result");
        }

        return switch (result.getStatus()) {
            case PENDING -> ReconciliationResult.REFUND_RESERVED;
            case PROCESSING -> ReconciliationResult.REFUND_IN_PROGRESS;
            case SUCCEEDED -> ReconciliationResult.REFUND_SUCCEEDED;
            case FAILED -> ReconciliationResult.REFUND_FAILED;
            case REQUIRES_RECONCILIATION ->
                    ReconciliationResult.REFUND_REQUIRES_RECONCILIATION;
        };
    }

    /**
     * Coordinates Checkout expiration for an authoritatively expired booking.
     * External gateway operations run outside database transactions.
     * Completed payments are routed through independent reconciliation.
     */
    public ReconciliationResult expireCheckout(String paymentId) {

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("Payment ID is required");
        }

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        requireCheckoutExpiryOutsideTransaction();

        String validatedPaymentId = paymentId.trim();

        if (validatedPaymentId.startsWith("wp07-series-")) {
            return expireRecurringCheckout(validatedPaymentId);
        }

        Payment existing = persistenceService
                .findPaymentById(validatedPaymentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found for checkout expiration"));

        if (!validatedPaymentId.equals(existing.getId())) {
            throw new IllegalStateException(
                    "Checkout expiration payment identity mismatch");
        }

        // Terminal payments must not trigger another gateway mutation.
        if (existing.getStatus() == PaymentStatus.FAILED) {
            return ReconciliationResult.CHECKOUT_ALREADY_FINALIZED;
        }

        Payment payment =
                transactionService.requireCheckoutExpiryEligibility(
                        validatedPaymentId);

        if (payment == null
                || !validatedPaymentId.equals(payment.getId())) {
            throw new IllegalStateException(
                    "Invalid checkout expiry eligibility result");
        }

        requireCheckoutExpiryOutsideTransaction();

        RecoveredCheckoutSession session =
                checkoutGateway.expireCheckoutSession(
                        payment.getGatewayRef(),
                        payment.getId(),
                        payment.getAmount(),
                        payment.getCurrency());

        requireCheckoutExpiryOutsideTransaction();

        if (session == null
                || !Objects.equals(
                        payment.getGatewayRef(), session.sessionId())
                || session.checkoutUrl() != null) {

            throw new IllegalStateException(
                    "Invalid checkout expiration result");
        }

        if ("expired".equals(session.status())
                && "unpaid".equals(session.paymentStatus())) {

            transactionService.finalizeExpiredCheckout(
                    payment, session);

            return ReconciliationResult.CHECKOUT_EXPIRED;
        }

        if ("complete".equals(session.status())) {

            if ("paid".equals(session.paymentStatus())) {
                return reconcilePayment(validatedPaymentId);
            }

            if ("unpaid".equals(session.paymentStatus())) {
                return ReconciliationResult.CHECKOUT_PAYMENT_PENDING;
            }
        }

        throw new IllegalStateException(
                "Checkout expiration requires reconciliation");
    }

    /**
     * Prevents external Checkout operations inside database transactions.
     */
    private static void requireCheckoutExpiryOutsideTransaction() {

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Checkout expiration must run outside a database transaction");
        }
    }

    private ReconciliationResult expireRecurringCheckout(String id) {
        var parent = transactionService.requireRecurringExpiryEligibility(id);
        if (parent.status() == RecurringSeriesPayment.Status.FAILED) {
            return ReconciliationResult.CHECKOUT_ALREADY_FINALIZED;
        }
        if (parent.status() == RecurringSeriesPayment.Status.CAPTURED) {
            return reconcilePayment(id);
        }
        requireCheckoutExpiryOutsideTransaction();
        var session = checkoutGateway.expireCheckoutSession(parent.gatewayRef(), id,
                parent.totalAmount(), parent.currency());
        requireCheckoutExpiryOutsideTransaction();
        if (session == null || !parent.gatewayRef().equals(session.sessionId())
                || session.checkoutUrl() != null) {
            throw new IllegalStateException("Invalid recurring checkout expiration result");
        }
        if ("expired".equals(session.status()) && "unpaid".equals(session.paymentStatus())) {
            transactionService.finalizeRecurringExpiredCheckout(parent, session);
            return ReconciliationResult.CHECKOUT_EXPIRED;
        }
        if ("complete".equals(session.status()) && "paid".equals(session.paymentStatus())) {
            return reconcilePayment(id);
        }
        if ("complete".equals(session.status()) && "unpaid".equals(session.paymentStatus())) {
            return ReconciliationResult.CHECKOUT_PAYMENT_PENDING;
        }
        throw new IllegalStateException("Recurring checkout expiration requires reconciliation");
    }

}
