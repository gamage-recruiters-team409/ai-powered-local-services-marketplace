package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession;
import com.gamagerecruiters.marketplace.modules.payment.service.StripePaymentReconciliationService.ReconciliationResult;

/**
 * Verifies gateway verification and reconciliation orchestration.
 *
 * External gateway calls and database finalization are mocked.
 */
class StripePaymentReconciliationServiceTest {

    private PaymentPersistenceService persistenceService;
    private PaymentCheckoutGateway checkoutGateway;
    private StripePaymentReconciliationTransactionService transactionService;
    private RefundTransactionService refundTransactionService;
    private RefundExecutionService refundExecutionService;
    private StripePaymentReconciliationService service;

    @BeforeEach
    void setUp() {
        persistenceService = mock(PaymentPersistenceService.class);
        checkoutGateway = mock(PaymentCheckoutGateway.class);
        transactionService =
                mock(StripePaymentReconciliationTransactionService.class);

        refundTransactionService = mock(RefundTransactionService.class);
        refundExecutionService = mock(RefundExecutionService.class);

        service = new StripePaymentReconciliationService(
                persistenceService,
                checkoutGateway,
                transactionService,
                refundTransactionService, refundExecutionService, true);
    }

    @AfterEach
    void cleanTransactionContext() {
        TransactionSynchronizationManager.setActualTransactionActive(false);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Payment initiatedPayment() {
        Payment payment = new Payment();

        payment.setId("pay_123");
        payment.setBookingId("booking_123");
        payment.setCustomerId("customer_123");
        payment.setGatewayRef("cs_test_123");
        payment.setAmount(new BigDecimal("100.00"));
        payment.setCurrency("LKR");
        payment.setRefundedAmount(BigDecimal.ZERO);
        payment.setStatus(PaymentStatus.INITIATED);

        return payment;
    }

    private VerifiedCheckoutPayment verifiedPayment() {
        return new VerifiedCheckoutPayment(
                "cs_test_123",
                "pay_123",
                "pi_test123",
                new BigDecimal("100.00"),
                "LKR");
    }

    private void mockPayment(Payment payment) {
        when(persistenceService.findPaymentById("pay_123"))
                .thenReturn(Optional.ofNullable(payment));
    }

    private void mockGateway(
            Optional<VerifiedCheckoutPayment> result) {

        when(checkoutGateway.retrieveVerifiedPayment(
                "cs_test_123",
                "pay_123",
                new BigDecimal("100.00"),
                "LKR"))
                .thenReturn(result);
    }

    @Test
    void verifiedPaymentIsFinalizedAfterGatewayVerification() {
        mockPayment(initiatedPayment());

        VerifiedCheckoutPayment verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenReturn(true);

        assertEquals(
                ReconciliationResult.CAPTURED,
                service.reconcilePayment("pay_123"));

        var order = inOrder(
                persistenceService,
                checkoutGateway,
                transactionService);

        order.verify(persistenceService)
                .findPaymentById("pay_123");

        order.verify(checkoutGateway)
                .retrieveVerifiedPayment(
                        "cs_test_123",
                        "pay_123",
                        new BigDecimal("100.00"),
                        "LKR");

        order.verify(transactionService)
                .finalizeVerifiedPayment(verified);
    }

    @Test
    void alreadyCapturedPaymentReturnsIdempotentResult() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setGatewayPaymentIntentId("pi_test123");
        payment.setPaidAt(Instant.now());

        mockPayment(payment);

        VerifiedCheckoutPayment verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenReturn(false);

        assertEquals(
                ReconciliationResult.ALREADY_CAPTURED,
                service.reconcilePayment("pay_123"));

        verify(transactionService)
                .finalizeVerifiedPayment(verified);
    }

    @Test
    void unverifiedPaymentDoesNotStartFinalization() {
        mockPayment(initiatedPayment());
        mockGateway(Optional.empty());

        assertEquals(
                ReconciliationResult.PAYMENT_NOT_VERIFIED,
                service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void disabledConfirmationRejectsBeforeExternalCalls() {
        var disabledService = new StripePaymentReconciliationService(
                persistenceService,
                checkoutGateway,
                transactionService,
                refundTransactionService, refundExecutionService, false);

        assertThrows(IllegalStateException.class,
                () -> disabledService.reconcilePayment("pay_123"));

        verifyNoInteractions(
                persistenceService,
                checkoutGateway,
                transactionService);
    }

    @Test
    void blankPaymentIdIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service.reconcilePayment(" "));

        verifyNoInteractions(
                persistenceService,
                checkoutGateway,
                transactionService);
    }

    @Test
    void activeTransactionIsRejected() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(
                persistenceService,
                checkoutGateway,
                transactionService);
    }

    @Test
    void activeSynchronizationIsRejected() {
        TransactionSynchronizationManager.initSynchronization();

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(
                persistenceService,
                checkoutGateway,
                transactionService);
    }

    @Test
    void missingPaymentIsRejected() {
        mockPayment(null);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService);
    }

    @Test
    void missingSessionReferenceIsRejected() {
        Payment payment = initiatedPayment();
        payment.setGatewayRef(null);
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService);
    }

    @Test
    void unresolvedCheckoutReservationIsRejected() {
        Payment payment = initiatedPayment();
        payment.setCheckoutReservationToken("checkout-token");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService);
    }

    @Test
    void unresolvedRefundReservationIsRejected() {
        Payment payment = initiatedPayment();
        payment.setRefundReservationToken("refund-token");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService);
    }

    @Test
    void refundedPaymentIsRejected() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUNDED);
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService);
    }

    @Test
    void mismatchedGatewayPaymentIdIsRejected() {
        mockPayment(initiatedPayment());

        mockGateway(Optional.of(new VerifiedCheckoutPayment(
                "cs_test_123",
                "pay_other",
                "pi_test123",
                new BigDecimal("100.00"),
                "LKR")));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void mismatchedGatewaySessionIsRejected() {
        mockPayment(initiatedPayment());

        mockGateway(Optional.of(new VerifiedCheckoutPayment(
                "cs_other",
                "pay_123",
                "pi_test123",
                new BigDecimal("100.00"),
                "LKR")));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void mismatchedGatewayAmountIsRejected() {
        mockPayment(initiatedPayment());

        mockGateway(Optional.of(new VerifiedCheckoutPayment(
                "cs_test_123",
                "pay_123",
                "pi_test123",
                new BigDecimal("200.00"),
                "LKR")));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void mismatchedGatewayCurrencyIsRejected() {
        mockPayment(initiatedPayment());

        mockGateway(Optional.of(new VerifiedCheckoutPayment(
                "cs_test_123",
                "pay_123",
                "pi_test123",
                new BigDecimal("100.00"),
                "USD")));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void mismatchedStoredPaymentIntentIsRejected() {
        Payment payment = initiatedPayment();
        payment.setGatewayPaymentIntentId("pi_other123");
        mockPayment(payment);

        mockGateway(Optional.of(verifiedPayment()));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void nullGatewayResultIsRejected() {
        mockPayment(initiatedPayment());
        mockGateway(null);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void gatewayFailureDoesNotTriggerFinalization() {
        mockPayment(initiatedPayment());

        when(checkoutGateway.retrieveVerifiedPayment(
                anyString(),
                anyString(),
                any(BigDecimal.class),
                anyString()))
                .thenThrow(new IllegalStateException(
                        "Gateway verification unavailable"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(transactionService);
    }

    @Test
    void finalizationFailureIsPropagatedWithoutRetry() {
        mockPayment(initiatedPayment());

        VerifiedCheckoutPayment verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenThrow(new IllegalStateException(
                        "Reconciliation transaction failed"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verify(transactionService, times(1))
                .finalizeVerifiedPayment(verified);

        verifyNoMoreInteractions(transactionService);
    }

    @Test
    void rejectedBookingTriggersAtomicRefundReservation() {
        mockPayment(initiatedPayment());

        var verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenThrow(bookingRejection());

        var operation = refundOperation(RefundStatus.PENDING);

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenReturn(operation);

        when(transactionService.reserveExpiredPaymentRefund(
                verified, refundTransactionService))
                .thenReturn(operation);

        assertEquals(ReconciliationResult.REFUND_RESERVED,
                service.reconcilePayment("pay_123"));

        var order = inOrder(transactionService, refundExecutionService);

        order.verify(transactionService)
                .finalizeVerifiedPayment(verified);

        order.verify(transactionService)
                .reserveExpiredPaymentRefund(
                        verified, refundTransactionService);

        order.verify(refundExecutionService)
                .executeReservedRefund("refund_123");
    }

    @Test
    void failedRefundReservationDoesNotReportSuccess() {
        mockPayment(initiatedPayment());

        var verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenThrow(bookingRejection());

        when(transactionService.reserveExpiredPaymentRefund(
                verified, refundTransactionService))
                .thenThrow(new IllegalStateException(
                        "Booking is not eligible for expired payment refund"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));
    }

    @Test
    void temporaryConfirmationFailureDoesNotReserveRefund() {
        mockPayment(initiatedPayment());

        var verified = verifiedPayment();
        mockGateway(Optional.of(verified));

        when(transactionService.finalizeVerifiedPayment(verified))
                .thenThrow(new IllegalStateException(
                        "Temporary confirmation failure"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verify(transactionService, never())
                .reserveExpiredPaymentRefund(any(), any());

        verifyNoInteractions(refundTransactionService, refundExecutionService);
    }

    private StripePaymentReconciliationTransactionService
            .BookingConfirmationRejectedException bookingRejection() {

        return new StripePaymentReconciliationTransactionService
                .BookingConfirmationRejectedException(
                        new com.gamagerecruiters.marketplace.common.exception
                                .ResourceConflictException(
                                        "INVALID_STATUS_TRANSITION",
                                        "Booking cannot be confirmed"));
    }

    @Test
    void resumesExistingExpiredRefundWithoutRepeatingCapture() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        mockPayment(payment);

        var operation = refundOperation(RefundStatus.PENDING);

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenReturn(operation);

        when(transactionService.recoverExpiredPaymentRefund("pay_123"))
                .thenReturn(operation);

        assertEquals(ReconciliationResult.REFUND_RESERVED,
                service.reconcilePayment("pay_123"));

        verify(transactionService)
                .recoverExpiredPaymentRefund("pay_123");

        verify(transactionService, never())
                .finalizeVerifiedPayment(any());

        verify(transactionService, never())
                .reserveExpiredPaymentRefund(any(), any());

        verifyNoInteractions(checkoutGateway, refundTransactionService);
    }

    @Test
    void ordinaryRefundReservationCannotEnterExpiredPaymentRecovery() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken("ordinary-refund-request");

        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(
                transactionService, checkoutGateway, refundTransactionService, refundExecutionService);
    }

    @Test
    void missingRefundReservationTokenPreventsRecovery() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);

        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(
                transactionService, checkoutGateway, refundTransactionService, refundExecutionService);
    }

    @Test
    void failedCommittedRefundRecoveryDoesNotReportSuccess() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        mockPayment(payment);

        when(transactionService.recoverExpiredPaymentRefund("pay_123"))
                .thenThrow(new IllegalStateException(
                        "Invalid committed refund reservation"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verify(transactionService, never())
                .finalizeVerifiedPayment(any());

        verify(transactionService, never())
                .reserveExpiredPaymentRefund(any(), any());

        verifyNoInteractions(checkoutGateway, refundTransactionService);
    }

    /**
     * Creates an expired-payment refund operation with a specific status.
     */
    private RefundOperation refundOperation(RefundStatus status) {

        RefundOperation operation = mock(RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");
        when(operation.getPaymentId()).thenReturn("pay_123");
        when(operation.getIdempotencyKey())
                .thenReturn("expired-payment-refund:pay_123");
        when(operation.getStatus()).thenReturn(status);

        return operation;
    }

    private void prepareExpiredRefundRecovery() {

        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        mockPayment(payment);

        RefundOperation operation = refundOperation(RefundStatus.PENDING);

        when(transactionService.recoverExpiredPaymentRefund("pay_123"))
                .thenReturn(operation);
    }

    @ParameterizedTest
    @EnumSource(RefundStatus.class)
    void mapsActualRefundExecutionOutcome(RefundStatus status) {

        prepareExpiredRefundRecovery();

        RefundOperation result = refundOperation(status);

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenReturn(result);

        ReconciliationResult expected = switch (status) {
            case PENDING -> ReconciliationResult.REFUND_RESERVED;
            case PROCESSING -> ReconciliationResult.REFUND_IN_PROGRESS;
            case SUCCEEDED -> ReconciliationResult.REFUND_SUCCEEDED;
            case FAILED -> ReconciliationResult.REFUND_FAILED;
            case REQUIRES_RECONCILIATION ->
                    ReconciliationResult.REFUND_REQUIRES_RECONCILIATION;
        };

        assertEquals(expected, service.reconcilePayment("pay_123"));

        var order = inOrder(transactionService, refundExecutionService);

        order.verify(transactionService)
                .recoverExpiredPaymentRefund("pay_123");

        order.verify(refundExecutionService)
                .executeReservedRefund("refund_123");

        verifyNoMoreInteractions(transactionService, refundExecutionService);
        verifyNoInteractions(checkoutGateway, refundTransactionService);
    }

    @Test
    void rejectsMismatchedRefundExecutionResult() {

        prepareExpiredRefundRecovery();

        RefundOperation result = refundOperation(RefundStatus.SUCCEEDED);

        when(result.getPaymentId()).thenReturn("different-payment");

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenReturn(result);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));
    }

    @Test
    void rejectsNullRefundExecutionResult() {

        prepareExpiredRefundRecovery();

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));
    }

    @Test
    void invalidReservationPreventsRefundExecution() {

        prepareExpiredRefundRecovery();

        RefundOperation operation = refundOperation(RefundStatus.PROCESSING);

        when(transactionService.recoverExpiredPaymentRefund("pay_123"))
                .thenReturn(operation);

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void executionFailureDoesNotRepeatRefundReservation() {

        prepareExpiredRefundRecovery();

        when(refundExecutionService.executeReservedRefund("refund_123"))
                .thenThrow(new IllegalStateException("Execution failed"));

        assertThrows(IllegalStateException.class,
                () -> service.reconcilePayment("pay_123"));

        verify(transactionService, times(1))
                .recoverExpiredPaymentRefund("pay_123");

        verify(refundExecutionService, times(1))
                .executeReservedRefund("refund_123");

        verifyNoMoreInteractions(transactionService, refundExecutionService);
    }

    @Test
    void expiresEligibleCheckout() {
        Payment payment = prepareCheckoutExpiry();
        RecoveredCheckoutSession session =
                checkoutExpiryResult("expired", "unpaid");

        mockCheckoutExpiryResult(session);

        assertEquals(ReconciliationResult.CHECKOUT_EXPIRED,
                service.expireCheckout("pay_123"));

        var order = inOrder(transactionService, checkoutGateway);

        order.verify(transactionService)
                .requireCheckoutExpiryEligibility("pay_123");

        order.verify(checkoutGateway).expireCheckoutSession(
                "cs_test_123", "pay_123",
                payment.getAmount(), "LKR");

        order.verify(transactionService)
                .finalizeExpiredCheckout(payment, session);

        verifyNoInteractions(refundTransactionService,
                refundExecutionService);
    }

    @Test
    void failedPaymentDoesNotRepeatCheckoutExpiration() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.FAILED);
        mockPayment(payment);

        assertEquals(ReconciliationResult.CHECKOUT_ALREADY_FINALIZED,
                service.expireCheckout("pay_123"));

        verifyNoInteractions(checkoutGateway, transactionService,
                refundTransactionService, refundExecutionService);
    }

    @Test
    void completedPaidCheckoutUsesExistingReconciliation() {
        prepareCheckoutExpiry();

        mockCheckoutExpiryResult(
                checkoutExpiryResult("complete", "paid"));

        mockGateway(Optional.of(verifiedPayment()));

        when(transactionService.finalizeVerifiedPayment(any()))
                .thenReturn(true);

        assertEquals(ReconciliationResult.CAPTURED,
                service.expireCheckout("pay_123"));

        verify(transactionService).finalizeVerifiedPayment(any());
        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void completedUnpaidCheckoutPreservesPayment() {
        prepareCheckoutExpiry();

        mockCheckoutExpiryResult(
                checkoutExpiryResult("complete", "unpaid"));

        assertEquals(ReconciliationResult.CHECKOUT_PAYMENT_PENDING,
                service.expireCheckout("pay_123"));

        verifyNoCheckoutExpiryFinalization();
        verify(transactionService, never())
                .finalizeVerifiedPayment(any());

        verifyNoInteractions(refundTransactionService,
                refundExecutionService);
    }

    @Test
    void ineligibleBookingPreventsGatewayExpiration() {
        mockPayment(initiatedPayment());

        when(transactionService.requireCheckoutExpiryEligibility("pay_123"))
                .thenThrow(new IllegalStateException("Booking not expired"));

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoInteractions(checkoutGateway);
        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void missingEligibilityResultPreventsGatewayExpiration() {
        mockPayment(initiatedPayment());

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoInteractions(checkoutGateway);
        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void gatewayExpirationFailurePreservesPayment() {
        prepareCheckoutExpiry();

        when(checkoutGateway.expireCheckoutSession(
                anyString(), anyString(), any(), anyString()))
                .thenThrow(new IllegalStateException("Gateway unavailable"));

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoCheckoutExpiryFinalization();
        verifyNoInteractions(refundTransactionService,
                refundExecutionService);
    }

    @Test
    void mismatchedExpiredSessionPreventsFinalization() {
        prepareCheckoutExpiry();

        mockCheckoutExpiryResult(new RecoveredCheckoutSession(
                "cs_other", null, "expired", "unpaid"));

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void expiredPaidSessionPreventsFinalization() {
        prepareCheckoutExpiry();

        mockCheckoutExpiryResult(
                checkoutExpiryResult("expired", "paid"));

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void nullExpiryResultPreventsFinalization() {
        prepareCheckoutExpiry();
        mockCheckoutExpiryResult(null);

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoCheckoutExpiryFinalization();
    }

    @Test
    void disabledReconciliationPreventsCheckoutExpiration() {
        var disabledService = new StripePaymentReconciliationService(
                persistenceService, checkoutGateway, transactionService,
                refundTransactionService, refundExecutionService, false);

        assertThrows(IllegalStateException.class,
                () -> disabledService.expireCheckout("pay_123"));

        verifyNoInteractions(persistenceService, checkoutGateway,
                transactionService);
    }

    @Test
    void activeTransactionPreventsCheckoutExpiration() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        assertThrows(IllegalStateException.class,
                () -> service.expireCheckout("pay_123"));

        verifyNoInteractions(persistenceService, checkoutGateway,
                transactionService);
    }

    private Payment prepareCheckoutExpiry() {
        Payment payment = initiatedPayment();
        mockPayment(payment);

        when(transactionService.requireCheckoutExpiryEligibility("pay_123"))
                .thenReturn(payment);

        return payment;
    }

    private RecoveredCheckoutSession checkoutExpiryResult(
            String status, String paymentStatus) {

        return new RecoveredCheckoutSession(
                "cs_test_123", null, status, paymentStatus);
    }

    private void mockCheckoutExpiryResult(
            RecoveredCheckoutSession result) {

        when(checkoutGateway.expireCheckoutSession(
                eq("cs_test_123"), eq("pay_123"),
                eq(new BigDecimal("100.00")), eq("LKR")))
                .thenReturn(result);
    }

    private void verifyNoCheckoutExpiryFinalization() {
        verify(transactionService, never())
                .finalizeExpiredCheckout(any(), any());
    }
}