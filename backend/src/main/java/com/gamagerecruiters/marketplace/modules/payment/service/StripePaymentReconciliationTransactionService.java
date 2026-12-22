package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession;

/**
 * Atomically finalizes independently verified Stripe payments.
 *
 * This service does not contact Stripe, fabricate webhook events
 * or execute external refunds. Booking confirmation and local capture must
 * succeed within the same MongoDB transaction.
 */
@Service
public class StripePaymentReconciliationTransactionService {
    private FinancialNotificationService financialNotifications = FinancialNotificationService.none();
    @org.springframework.beans.factory.annotation.Autowired
    void setFinancialNotifications(FinancialNotificationService notifications) {
        this.financialNotifications = java.util.Objects.requireNonNull(notifications);
    }

    private RefundTransactionService recurringRefundTransactions;

    @org.springframework.beans.factory.annotation.Autowired
    void setRecurringRefundTransactions(RefundTransactionService refunds) {
        this.recurringRefundTransactions = java.util.Objects.requireNonNull(refunds);
    }

    private final MongoTemplate mongoTemplate;
    private final TransactionTemplate transactionTemplate;
    private final BookingPaymentConfirmationService confirmationService;
    private final boolean bookingConfirmationEnabled;

    private final PaymentStatusTransitionService transitionService =
            new PaymentStatusTransitionService();

    public StripePaymentReconciliationTransactionService(
            MongoTemplate mongoTemplate,
            PlatformTransactionManager transactionManager,
            BookingPaymentConfirmationService confirmationService,
            @Value("${app.payment.booking-confirmation.enabled:false}")
            boolean bookingConfirmationEnabled) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager));
        this.confirmationService =
                Objects.requireNonNull(confirmationService);
        this.bookingConfirmationEnabled = bookingConfirmationEnabled;
    }

    /**
     * Finalizes a gateway-verified payment using its persisted identity.
     *
     * @return true for a newly captured payment, false for an
     *         already captured payment with successful confirmation
     */
    boolean finalizeVerifiedPayment(VerifiedCheckoutPayment verified) {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Reconciliation requires an independent transaction");
        }

        validateVerifiedPayment(verified);

        return Boolean.TRUE.equals(
                transactionTemplate.execute(status -> {

                    if (!TransactionSynchronizationManager.hasResource(
                            mongoTemplate.getMongoDatabaseFactory())) {
                        throw new IllegalStateException(
                                "Reconciliation requires a MongoDB transaction");
                    }

                    if (verified.paymentId().startsWith("wp07-series-")) {
                        boolean captured = new RecurringSeriesCaptureService(mongoTemplate, confirmationService, bookingConfirmationEnabled).captureWithinTransaction(verified, false, recurringRefundTransactions); if (captured) { financialNotifications.send("PAYMENT_SUCCESSFUL", loadRecurringSeries(verified.paymentId()).plan().customerId(), null); } return captured;
                    }
                    Payment payment = mongoTemplate.findById(
                            verified.paymentId(), Payment.class);

                    validateStoredPayment(payment, verified);

                    boolean alreadyCaptured =
                            payment.getStatus() == PaymentStatus.CAPTURED;

                    if (!alreadyCaptured) {
                        capturePayment(payment, verified);
                    } else {
                        guardCapturedPayment(payment, verified);
                    }

                    // A rejected confirmation rolls back local capture.
                    // The caller must handle recovery outside this transaction.
                    try {
                        confirmationService.confirmVerifiedPayment(payment);

                    } catch (ResourceConflictException exception) {

                        if (!alreadyCaptured
                                && "INVALID_STATUS_TRANSITION".equals(
                                        exception.getErrorCode())) {

                            throw new BookingConfirmationRejectedException(
                                    exception);
                        }

                        throw exception;
                    }

                    if (!alreadyCaptured && bookingConfirmationEnabled) { financialNotifications.send("PAYMENT_SUCCESSFUL", payment.getCustomerId(), payment.getBookingId()); }
            return !alreadyCaptured;
                }));
    }

    /**
     * Captures a verified payment for an expired booking and reserves its
     * full refund within the same MongoDB transaction.
     *
     * No external refund request is made before the transaction commits.
     */
    RefundOperation reserveExpiredPaymentRefund(
            VerifiedCheckoutPayment verified,
            RefundTransactionService refundTransactionService) {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException(
                    "Expired payment recovery requires an independent transaction");
        }

        Objects.requireNonNull(refundTransactionService);
        validateVerifiedPayment(verified);

        return Objects.requireNonNull(
                transactionTemplate.execute(status -> {

                    if (!TransactionSynchronizationManager
                            .isActualTransactionActive()
                            || !TransactionSynchronizationManager.hasResource(
                                    mongoTemplate.getMongoDatabaseFactory())) {

                        throw new IllegalStateException(
                                "Expired payment recovery requires a MongoDB transaction");
                    }

                    Payment payment = mongoTemplate.findById(
                            verified.paymentId(), Payment.class);

                    validateStoredPayment(payment, verified);

                    if (payment.getStatus() != PaymentStatus.INITIATED) {
                        throw new IllegalStateException(
                                "Expired payment recovery requires an initiated payment");
                    }

                    confirmationService.requireTerminalUnpaidBookingForRefund(payment);

                    capturePayment(payment, verified);

                    String idempotencyKey =
                            "expired-payment-refund:" + payment.getId();

                    RefundOperation operation =
                            refundTransactionService.reserveRefund(
                                    payment.getId(),
                                    idempotencyKey,
                                    payment.getAmount());

                    Payment reservedPayment = mongoTemplate.findById(
                            payment.getId(), Payment.class);

                    validateExpiredRefundReservation(
                            reservedPayment, operation);

                    // Preserve the financial identity verified before capture.
                    if (!Objects.equals(payment.getId(), reservedPayment.getId())
                            || !Objects.equals(payment.getBookingId(),
                                    reservedPayment.getBookingId())
                            || !Objects.equals(payment.getCustomerId(),
                                    reservedPayment.getCustomerId())
                            || !Objects.equals(verified.sessionId(),
                                    reservedPayment.getGatewayRef())
                            || !Objects.equals(verified.paymentIntentId(),
                                    reservedPayment.getGatewayPaymentIntentId())
                            || verified.amount().compareTo(
                                    reservedPayment.getAmount()) != 0
                            || !verified.currency().equalsIgnoreCase(
                                    reservedPayment.getCurrency())) {

                        throw new IllegalStateException(
                                "Reserved refund does not match verified payment");
                    }

                    return operation;
                }));
    }

    /**
     * Conditionally captures the expected initiated payment.
     */
    private void capturePayment(
            Payment payment,
            VerifiedCheckoutPayment verified) {

        transitionService.validateTransition(
                PaymentStatus.INITIATED,
                PaymentStatus.AUTHORIZED);

        transitionService.validateTransition(
                PaymentStatus.AUTHORIZED,
                PaymentStatus.CAPTURED);

        Query query = Query.query(
                Criteria.where("_id").is(payment.getId())
                        .and("bookingId").is(payment.getBookingId())
                        .and("customerId").is(payment.getCustomerId())
                        .and("status").is(PaymentStatus.INITIATED)
                        .and("gatewayRef").is(verified.sessionId())
                        .and("amount").is(payment.getAmount())
                        .and("currency").is(payment.getCurrency())
                        .and("commissionRate").is(payment.getCommissionRate())
                        .and("commissionAmount").is(payment.getCommissionAmount())
                        .and("refundedAmount").is(payment.getRefundedAmount())
                        .and("checkoutReservationToken").is(null)
                        .and("checkoutReservedAt").is(null)
                        .and("checkoutSubmissionStarted").is(null)
                        .and("refundReservationToken").is(null)
                        .and("refundReservedAt").is(null)
                        .and("paidAt").is(null)
                        .orOperator(
                                Criteria.where("gatewayPaymentIntentId")
                                        .is(null),
                                Criteria.where("gatewayPaymentIntentId")
                                        .is(verified.paymentIntentId())));

        Instant now = Instant.now();

        Update update = new Update()
                .set("status", PaymentStatus.CAPTURED)
                .set("gatewayPaymentIntentId", verified.paymentIntentId())
                .set("receiptReference", "RCT-" + payment.getId())
                .set("paidAt", now)
                .set("updatedAt", now);

        if (verified.paymentMethod() != null) {
            update.set("paymentMethod", verified.paymentMethod());
        }

        if (mongoTemplate.updateFirst(
                query, update, Payment.class).getModifiedCount() != 1) {

            throw new IllegalStateException(
                    "Concurrent reconciliation capture detected");
        }
    }

    /**
     * Rejects incomplete or malformed gateway verification results.
     */
    /**
     * Establishes a conditional write on an already captured payment.
     *
     * This prevents booking confirmation from committing against a stale
     * payment snapshot when a concurrent financial transaction modifies
     * the same payment.
     */
    private void guardCapturedPayment(
            Payment payment,
            VerifiedCheckoutPayment verified) {

        Query query = Query.query(
                Criteria.where("_id").is(payment.getId())
                        .and("bookingId").is(payment.getBookingId())
                        .and("customerId").is(payment.getCustomerId())
                        .and("status").is(PaymentStatus.CAPTURED)
                        .and("gatewayRef").is(verified.sessionId())
                        .and("gatewayPaymentIntentId")
                                .is(verified.paymentIntentId())
                        .and("amount").is(payment.getAmount())
                        .and("currency").is(payment.getCurrency())
                        .and("commissionRate").is(payment.getCommissionRate())
                        .and("commissionAmount").is(payment.getCommissionAmount())
                        .and("refundedAmount").is(payment.getRefundedAmount())
                        .and("paidAt").is(payment.getPaidAt())
                        .and("updatedAt").is(payment.getUpdatedAt())
                        .and("checkoutReservationToken").is(null)
                        .and("checkoutReservedAt").is(null)
                        .and("checkoutSubmissionStarted").is(null)
                        .and("refundReservationToken").is(null)
                        .and("refundReservedAt").is(null));

        // Ensure the update changes the persisted millisecond timestamp.
        Instant now = Instant.now();
        Instant previous = payment.getUpdatedAt();

        if (previous != null
                && now.toEpochMilli() <= previous.toEpochMilli()) {
            now = Instant.ofEpochMilli(previous.toEpochMilli() + 1);
        }

        Update update = new Update()
                .set("updatedAt", now);

        if (mongoTemplate.updateFirst(
                query, update, Payment.class).getModifiedCount() != 1) {

            throw new IllegalStateException(
                    "Concurrent financial update detected during reconciliation");
        }
    }

    java.util.List<RefundOperation> reserveRecurringExpiredRefunds(
            VerifiedCheckoutPayment verified, RefundTransactionService refunds) {
        requireIndependentCheckoutExpiryTransaction();
        validateVerifiedPayment(verified);
        return transactionTemplate.execute(status -> {
            requireCheckoutExpiryMongoTransaction();
            if (!new RecurringSeriesCaptureService(mongoTemplate, confirmationService,
                    bookingConfirmationEnabled).captureWithinTransaction(verified, true)) {
                throw new IllegalStateException("Recurring late capture already finalized");
            }
            var parent = loadRecurringSeries(verified.paymentId());
            var operations = new java.util.ArrayList<RefundOperation>();
            for (var allocation : parent.plan().allocations()) {
                String id = com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity
                        .recurringVisitPaymentId(allocation.bookingId(), parent.plan().seriesId(), parent.id());
                var operation = refunds.reserveRefund(id, "expired-payment-refund:" + id, allocation.amount());
                validateExpiredRefundReservation(mongoTemplate.findById(id, Payment.class), operation);
                operations.add(operation);
            }
            return operations;
        });
    }

    java.util.List<RefundOperation> loadRecurringExpiredRefunds(RecurringSeriesPayment parent) {
        var operations = new java.util.ArrayList<RefundOperation>();
        for (var allocation : parent.plan().allocations()) {
            String id = com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity
                    .recurringVisitPaymentId(allocation.bookingId(), parent.plan().seriesId(), parent.id());
            var operation = mongoTemplate.findOne(Query.query(Criteria.where("idempotencyKey")
                    .is("expired-payment-refund:" + id)), RefundOperation.class);
            if (operation != null) {
                if (!id.equals(operation.getPaymentId()) || !allocation.bookingId().equals(operation.getBookingId())
                        || operation.getAmount() == null || allocation.amount().compareTo(operation.getAmount()) != 0
                        || !parent.currency().equals(operation.getCurrency())
                        || !Objects.equals(parent.gatewayPaymentIntentId(), operation.getGatewayPaymentReference())) {
                    throw new IllegalStateException("Recurring refund identity mismatch");
                }
                operations.add(operation);
            }
        }

        return operations;
    }

    RecurringSeriesPayment loadRecurringSeries(String paymentId) {
        return mongoTemplate.findById(paymentId, RecurringSeriesPayment.class);
    }

    private static void validateVerifiedPayment(
            VerifiedCheckoutPayment verified) {

        if (verified == null
                || verified.paymentId() == null
                || verified.paymentId().isBlank()
                || verified.sessionId() == null
                || !verified.sessionId().startsWith("cs_")
                || verified.paymentIntentId() == null
                || !verified.paymentIntentId().matches("pi_[A-Za-z0-9]+")
                || verified.amount() == null
                || verified.amount().signum() <= 0
                || verified.currency() == null
                || verified.currency().isBlank()) {

            throw new IllegalArgumentException(
                    "Invalid verified reconciliation payment");
        }
    }

    /**
     * Validates persisted financial identity and reservation state.
     */
    private static void validateStoredPayment(
            Payment payment,
            VerifiedCheckoutPayment verified) {

        if (payment == null
                || !verified.paymentId().equals(payment.getId())
                || !verified.sessionId().equals(payment.getGatewayRef())
                || payment.getAmount() == null
                || payment.getAmount().compareTo(verified.amount()) != 0
                || !verified.currency().equalsIgnoreCase(payment.getCurrency())
                || payment.getRefundedAmount() == null
                || payment.getRefundedAmount().signum() != 0
                || payment.getCheckoutReservationToken() != null
                || payment.getCheckoutReservedAt() != null
                || payment.getCheckoutSubmissionStarted() != null
                || payment.getRefundReservationToken() != null
                || payment.getRefundReservedAt() != null) {

            throw new IllegalStateException(
                    "Stored reconciliation payment details mismatch");
        }

        if (payment.getStatus() != PaymentStatus.INITIATED
                && payment.getStatus() != PaymentStatus.CAPTURED) {

            throw new IllegalStateException(
                    "Payment is not eligible for reconciliation capture");
        }

        String storedIntent = payment.getGatewayPaymentIntentId();

        if (storedIntent != null
                && !verified.paymentIntentId().equals(storedIntent)) {

            throw new IllegalStateException(
                    "Stored PaymentIntent identity mismatch");
        }

        if (payment.getStatus() == PaymentStatus.CAPTURED
                && (storedIntent == null || payment.getPaidAt() == null)) {

            throw new IllegalStateException(
                    "Previously captured payment is incomplete");
        }

        if (payment.getStatus() == PaymentStatus.INITIATED
                && payment.getPaidAt() != null) {

            throw new IllegalStateException(
                    "Initiated payment has inconsistent capture details");
        }
    }

    /**
     * Identifies a rejected booking transition during initial reconciliation.
     * Refund eligibility must still be independently revalidated.
     */
    static final class BookingConfirmationRejectedException
            extends RuntimeException {

        private static final long serialVersionUID = 1L;

        BookingConfirmationRejectedException(
                ResourceConflictException cause) {

            super("Booking rejected verified payment confirmation", cause);
        }
    }

    /**
     * Verifies that an expired payment owns a complete, pending
     * full-refund reservation before committing or resuming recovery.
     */
    private void validateExpiredRefundReservation(
            Payment payment,
            RefundOperation operation) {

        validateExpiredRefundReservation(
                payment,
                operation,
                RefundOperation.RefundStatus.PENDING);
    }

    /**
     * Validates a reservation against its required lifecycle state.
     */
    private void validateExpiredRefundReservation(
            Payment payment,
            RefundOperation operation,
            RefundOperation.RefundStatus expectedStatus) {

        if (payment == null || operation == null
                || payment.getId() == null
                || operation.getId() == null
                || operation.getId().isBlank()
                || payment.getStatus() != PaymentStatus.REFUND_PENDING
                || operation.getStatus() != expectedStatus
                || !payment.getId().equals(operation.getPaymentId())
                || !Objects.equals(payment.getBookingId(),
                        operation.getBookingId())
                || !("expired-payment-refund:" + payment.getId())
                        .equals(operation.getIdempotencyKey())
                || !Objects.equals(operation.getIdempotencyKey(),
                        payment.getRefundReservationToken())
                || payment.getRefundReservedAt() == null
                || operation.getDisputeId() != null
                || operation.getGatewayRefundReference() != null
                || payment.getPaidAt() == null
                || operation.getGatewayPaymentReference() == null
                || !operation.getGatewayPaymentReference().matches("pi_[A-Za-z0-9]+")
                || !Objects.equals(payment.getRecurringSeriesPaymentId() == null
                        ? payment.getGatewayPaymentIntentId()
                        : new PaymentCaptureEvidenceResolver(mongoTemplate).resolvePaymentIntent(payment),
                        operation.getGatewayPaymentReference())
                || payment.getCurrency() == null
                || !payment.getCurrency().equalsIgnoreCase(
                        operation.getCurrency())
                || payment.getAmount() == null
                || payment.getAmount().signum() <= 0
                || operation.getAmount() == null
                || payment.getAmount().compareTo(
                        operation.getAmount()) != 0
                || payment.getRefundedAmount() == null
                || payment.getRefundedAmount().signum() != 0
                || payment.getCheckoutReservationToken() != null
                || payment.getCheckoutReservedAt() != null
                || payment.getCheckoutSubmissionStarted() != null) {

            throw new IllegalStateException(
                    "Invalid expired payment refund reservation");
        }

        var reservation = operation.getReservation();

        if (reservation == null
                || reservation.originalPaymentStatus()
                        != PaymentStatus.CAPTURED
                || reservation.previouslyRefundedAmount().signum() != 0
                || !Boolean.TRUE.equals(
                        reservation.verifiedUnrecognizedEarnings())
                || reservation.totalAllocatedEarnings().signum() != 0) {

            throw new IllegalStateException(
                    "Invalid expired payment refund allocation");
        }

        RefundReservationIntegrityValidator.validate(
                mongoTemplate, payment, operation, reservation);
    }

    /**
     * Recovers an existing expired-payment refund reservation without
     * creating another capture or refund operation.
     *
     * Only a verified pending reservation is eligible for recovery.
     * Gateway execution must occur outside this transaction.
     */
    RefundOperation recoverExpiredPaymentRefund(String paymentId) {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "Payment ID is required");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Refund recovery requires an independent transaction");
        }

        return Objects.requireNonNull(
                transactionTemplate.execute(status -> {

                    if (!TransactionSynchronizationManager
                            .isActualTransactionActive()
                            || !TransactionSynchronizationManager.hasResource(
                                    mongoTemplate.getMongoDatabaseFactory())) {

                        throw new IllegalStateException(
                                "Refund recovery requires a MongoDB transaction");
                    }

                    Payment payment = mongoTemplate.findById(
                            paymentId, Payment.class);

                    if (payment == null
                            || !paymentId.equals(payment.getId())
                            || payment.getStatus()
                                    != PaymentStatus.REFUND_PENDING) {

                        throw new IllegalStateException(
                                "Payment has no recoverable refund reservation");
                    }

                    String idempotencyKey =
                            "expired-payment-refund:" + paymentId;

                    RefundOperation operation = mongoTemplate.findOne(
                            Query.query(Criteria.where("idempotencyKey")
                                    .is(idempotencyKey)),
                            RefundOperation.class);

                    validateExpiredRefundReservation(
                            payment, operation);

                    confirmationService
                            .requireTerminalUnpaidBookingForRefund(payment);

                    return operation;
                }));
    }

    /**
     * Revalidates a committed expired-payment refund claim before
     * external gateway submission.
     *
     * This read-only transaction verifies the current booking state
     * and persisted financial reservation without contacting Stripe.
     *
     * @param operationId claimed refund operation identifier
     * @param paymentId associated payment identifier
     */
    void validateClaimedExpiredRefund(
            String operationId,
            String paymentId) {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (operationId == null || operationId.isBlank()
                || paymentId == null || paymentId.isBlank()) {

            throw new IllegalArgumentException(
                    "Refund operation and payment IDs are required");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Claimed refund validation requires an independent transaction");
        }

        transactionTemplate.executeWithoutResult(status -> {

            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.hasResource(
                            mongoTemplate.getMongoDatabaseFactory())) {

                throw new IllegalStateException(
                        "Claimed refund validation requires a MongoDB transaction");
            }

            Payment payment = mongoTemplate.findById(
                    paymentId, Payment.class);

            RefundOperation operation = mongoTemplate.findById(
                    operationId, RefundOperation.class);

            if (payment == null
                    || operation == null
                    || !paymentId.equals(payment.getId())
                    || !operationId.equals(operation.getId())) {

                throw new IllegalStateException(
                        "Claimed expired refund identity mismatch");
            }

            validateExpiredRefundReservation(
                    payment,
                    operation,
                    RefundOperation.RefundStatus.PROCESSING);

            confirmationService.requireTerminalUnpaidBookingForRefund(payment);
        });
    }

    /**
     * Loads an eligible unpaid payment for external Checkout expiration.
     * The transaction must finish before any Stripe request is submitted.
     */
    Payment requireCheckoutExpiryEligibility(String paymentId) {

        requireIndependentCheckoutExpiryTransaction();

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("Payment ID is required");
        }

        return Objects.requireNonNull(
                transactionTemplate.execute(status -> {

                    requireCheckoutExpiryMongoTransaction();

                    Payment payment = mongoTemplate.findById(
                            paymentId, Payment.class);

                    validateCheckoutExpiryPayment(payment, paymentId);

                    confirmationService.requireTerminalUnpaidBookingForCheckout(
                            payment);

                    return payment;
                }));
    }

    /**
     * Prevents expiration of captured, reserved or ambiguous payments.
     */
    private static void validateCheckoutExpiryPayment(
            Payment payment, String paymentId) {

        if (payment == null
                || !paymentId.equals(payment.getId())
                || payment.getStatus() != PaymentStatus.INITIATED
                || payment.getBookingId() == null
                || payment.getBookingId().isBlank()
                || payment.getCustomerId() == null
                || payment.getCustomerId().isBlank()
                || payment.getGatewayRef() == null
                || !payment.getGatewayRef().startsWith("cs_")
                || payment.getGatewayPaymentIntentId() != null
                || payment.getPaidAt() != null
                || payment.getAmount() == null
                || payment.getAmount().signum() <= 0
                || payment.getCurrency() == null
                || payment.getCurrency().isBlank()
                || payment.getRefundedAmount() == null
                || payment.getRefundedAmount().signum() != 0
                || payment.getCheckoutReservationToken() != null
                || payment.getCheckoutReservedAt() != null
                || payment.getCheckoutSubmissionStarted() != null
                || payment.getRefundReservationToken() != null
                || payment.getRefundReservedAt() != null) {

            throw new IllegalStateException(
                    "Payment is not eligible for checkout expiration");
        }
    }

    /**
     * Requires independent, explicitly enabled expiry coordination.
     */
    private void requireIndependentCheckoutExpiryTransaction() {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment reconciliation is disabled");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.hasResource(
                        mongoTemplate.getMongoDatabaseFactory())) {

            throw new IllegalStateException(
                    "Checkout expiry requires an independent transaction");
        }
    }

    /**
     * Ensures expiry eligibility is evaluated within a MongoDB transaction.
     */
    private void requireCheckoutExpiryMongoTransaction() {

        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(
                        mongoTemplate.getMongoDatabaseFactory())) {

            throw new IllegalStateException(
                    "Checkout expiry requires a MongoDB transaction");
        }
    }

    /**
     * Finalizes an independently verified expired and unpaid Checkout
     * Session without overwriting concurrent financial state changes.
     */
    void finalizeExpiredCheckout(
            Payment expected,
            RecoveredCheckoutSession expiredSession) {

        requireIndependentCheckoutExpiryTransaction();

        Objects.requireNonNull(expected, "Expected payment is required");
        Objects.requireNonNull(expiredSession, "Expired session is required");

        String paymentId = expected.getId();

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("Payment ID is required");
        }

        validateCheckoutExpiryPayment(expected, paymentId);

        if (!expected.getGatewayRef().equals(expiredSession.sessionId())
                || !"expired".equals(expiredSession.status())
                || !"unpaid".equals(expiredSession.paymentStatus())
                || expiredSession.checkoutUrl() != null) {

            throw new IllegalStateException(
                    "Checkout expiration is not financially verified");
        }

        transactionTemplate.executeWithoutResult(status -> {

            requireCheckoutExpiryMongoTransaction();

            Payment current = mongoTemplate.findById(
                    paymentId, Payment.class);

            validateCheckoutExpiryPayment(current, paymentId);

            if (!Objects.equals(expected.getBookingId(), current.getBookingId())
                    || !Objects.equals(expected.getCustomerId(), current.getCustomerId())
                    || !Objects.equals(expected.getGatewayRef(), current.getGatewayRef())
                    || !Objects.equals(expected.getCurrency(), current.getCurrency())
                    || expected.getAmount().compareTo(current.getAmount()) != 0
                    || !Objects.equals(expected.getCommissionRate(), current.getCommissionRate())
                    || !Objects.equals(expected.getCommissionAmount(), current.getCommissionAmount())
                    || !Objects.equals(expected.getUpdatedAt(), current.getUpdatedAt())) {

                throw new IllegalStateException(
                        "Payment changed during checkout expiration");
            }

            confirmationService.requireTerminalUnpaidBookingForCheckout(current);

            Query query = Query.query(
                    Criteria.where("_id").is(paymentId)
                            .and("status").is(PaymentStatus.INITIATED)
                            .and("bookingId").is(current.getBookingId())
                            .and("customerId").is(current.getCustomerId())
                            .and("gatewayRef").is(current.getGatewayRef())
                            .and("amount").is(current.getAmount())
                            .and("currency").is(current.getCurrency())
                            .and("commissionRate").is(current.getCommissionRate())
                            .and("commissionAmount").is(current.getCommissionAmount())
                            .and("refundedAmount").is(current.getRefundedAmount())
                            .and("updatedAt").is(current.getUpdatedAt())
                            .and("gatewayPaymentIntentId").is(null)
                            .and("paidAt").is(null)
                            .and("checkoutReservationToken").is(null)
                            .and("checkoutReservedAt").is(null)
                            .and("checkoutSubmissionStarted").is(null)
                            .and("refundReservationToken").is(null)
                            .and("refundReservedAt").is(null));

            Update update = new Update()
                    .set("status", PaymentStatus.FAILED)
                    .set("updatedAt", Instant.now());

            if (mongoTemplate.updateFirst(
                    query, update, Payment.class).getModifiedCount() != 1) {

                throw new IllegalStateException(
                        "Concurrent payment change prevented checkout finalization");
            }
            financialNotifications.send("PAYMENT_FAILED", current.getCustomerId(), current.getBookingId());
        });
    }

    RecurringSeriesPayment requireRecurringExpiryEligibility(String id) {
        requireIndependentCheckoutExpiryTransaction();
        return transactionTemplate.execute(status -> {
            requireCheckoutExpiryMongoTransaction();
            var parent = loadRecurringSeries(id);
            validateRecurringExpiry(parent, id);
            if (parent.status() == RecurringSeriesPayment.Status.INITIATED) {
                recurringExpiryVisits(parent);
            }
            return parent;
        });
    }

    private void validateRecurringExpiry(RecurringSeriesPayment parent, String id) {
        if (parent == null || !id.equals(parent.id())
                || parent.gatewayRef() == null || !parent.gatewayRef().startsWith("cs_")
                || parent.checkoutReservationToken() != null
                || parent.checkoutReservedAt() != null
                || parent.checkoutSubmissionStarted() != null) {
            throw new IllegalStateException("Invalid recurring checkout expiry identity");
        }
        if (parent.status() == RecurringSeriesPayment.Status.INITIATED
                && (parent.paidAt() != null || parent.gatewayPaymentIntentId() != null)) {
            throw new IllegalStateException("Recurring checkout has capture evidence");
        }
    }

    private java.util.List<Payment> recurringExpiryVisits(RecurringSeriesPayment parent) {
        var visits = new java.util.ArrayList<Payment>();
        boolean hasTerminalUnpaidVisit = false;
        if (mongoTemplate.count(Query.query(Criteria.where("recurringSeriesPaymentId")
                .is(parent.id())), Payment.class) != parent.plan().allocations().size()) {
            throw new IllegalStateException("Recurring expiry allocation count mismatch");
        }
        for (var allocation : parent.plan().allocations()) {
            var visit = mongoTemplate.findById(
                    com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity
                            .recurringVisitPaymentId(allocation.bookingId(), parent.plan().seriesId(), parent.id()), Payment.class);
            RecurringSeriesCaptureService.validateVisit(parent, allocation, visit);
            if (confirmationService.isTerminalUnpaidBooking(visit)) {
                hasTerminalUnpaidVisit = true;
            }
            visits.add(visit);
        }

        if (!hasTerminalUnpaidVisit) {
            throw new IllegalStateException(
                    "Recurring checkout has no terminal unpaid visits");
        }

        return visits;
    }

    void finalizeRecurringExpiredCheckout(RecurringSeriesPayment expected,
            RecoveredCheckoutSession session) {
        requireIndependentCheckoutExpiryTransaction();
        Objects.requireNonNull(expected);
        if (session == null || !Objects.equals(expected.gatewayRef(), session.sessionId())
                || !"expired".equals(session.status()) || !"unpaid".equals(session.paymentStatus())
                || session.checkoutUrl() != null) {
            throw new IllegalStateException("Recurring expiry is not financially verified");
        }
        transactionTemplate.executeWithoutResult(status -> {
            requireCheckoutExpiryMongoTransaction();
            var current = loadRecurringSeries(expected.id());
            validateRecurringExpiry(current, expected.id());
            if (!expected.equals(current) || current.status() != RecurringSeriesPayment.Status.INITIATED) {
                throw new IllegalStateException("Recurring payment changed during expiry");
            }
            var visits = recurringExpiryVisits(current);
            Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            if (now.isBefore(current.updatedAt())) {
                throw new IllegalStateException("Invalid recurring expiry timestamp");
            }
            var parentQuery = Query.query(Criteria.where("_id").is(current.id())
                    .and("status").is(RecurringSeriesPayment.Status.INITIATED)
                    .and("gatewayRef").is(current.gatewayRef())
                    .and("gatewayPaymentIntentId").is(null).and("paidAt").is(null)
                    .and("checkoutReservationToken").is(null)
                    .and("checkoutReservedAt").is(null).and("checkoutSubmissionStarted").is(null)
                    .and("updatedAt").is(current.updatedAt()));
            if (mongoTemplate.updateFirst(parentQuery, new Update()
                    .set("status", RecurringSeriesPayment.Status.FAILED)
                    .set("checkoutExpiryVerifiedAt", now)
                    .set("updatedAt", now),
                    RecurringSeriesPayment.class).getModifiedCount() != 1) {
                throw new IllegalStateException("Concurrent recurring expiry detected");
            }
            for (Payment visit : visits) {
                if (visit.getUpdatedAt() == null || now.isBefore(visit.getUpdatedAt())) {
                    throw new IllegalStateException("Invalid recurring visit expiry timestamp");
                }
                var query = Query.query(Criteria.where("_id").is(visit.getId())
                        .and("recurringSeriesPaymentId").is(current.id())
                        .and("status").is(PaymentStatus.INITIATED)
                        .and("bookingId").is(visit.getBookingId()).and("customerId").is(visit.getCustomerId())
                        .and("categoryId").is(visit.getCategoryId()).and("currency").is(visit.getCurrency())
                        .and("amount").is(visit.getAmount()).and("commissionRate").is(visit.getCommissionRate())
                        .and("commissionAmount").is(visit.getCommissionAmount())
                        .and("refundedAmount").is(visit.getRefundedAmount())
                        .and("gatewayRef").is(null).and("gatewayPaymentIntentId").is(null)
                        .and("paidAt").is(null).and("checkoutReservationToken").is(null)
                        .and("checkoutReservedAt").is(null).and("checkoutSubmissionStarted").is(null)
                        .and("refundReservationToken").is(null).and("refundReservedAt").is(null)
                        .and("updatedAt").is(visit.getUpdatedAt()));
                if (mongoTemplate.updateFirst(query, new Update().set("status", PaymentStatus.FAILED)
                        .set("updatedAt", now), Payment.class).getModifiedCount() != 1) {
                    throw new IllegalStateException("Concurrent recurring visit expiry detected");
                }
            }
            financialNotifications.send("PAYMENT_FAILED", current.plan().customerId(), null);
        });
    }

}
