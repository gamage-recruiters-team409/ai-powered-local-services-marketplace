package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.mongodb.client.result.UpdateResult;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;

/**
 * Verifies reconciliation transaction decisions and failure handling.
 *
 * MongoDB operations are mocked; actual database atomicity requires
 * separate integration tests.
 */
class StripePaymentReconciliationTransactionServiceTest {

    private MongoTemplate mongoTemplate;
    private MongoDatabaseFactory databaseFactory;
    private PlatformTransactionManager transactionManager;
    private TransactionStatus transactionStatus;
    private BookingPaymentConfirmationService confirmationService;
    private StripePaymentReconciliationTransactionService service;

    @BeforeEach
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);
        databaseFactory = mock(MongoDatabaseFactory.class);
        transactionManager = mock(PlatformTransactionManager.class);
        transactionStatus = mock(TransactionStatus.class);
        confirmationService = mock(BookingPaymentConfirmationService.class);

        when(mongoTemplate.getMongoDatabaseFactory())
                .thenReturn(databaseFactory);

        when(transactionManager.getTransaction(any()))
                .thenAnswer(invocation -> {
                    TransactionSynchronizationManager.bindResource(
                            databaseFactory, new Object());

                    TransactionSynchronizationManager
                            .setActualTransactionActive(true);

                    return transactionStatus;
                });

        service = new StripePaymentReconciliationTransactionService(
                mongoTemplate,
                transactionManager,
                confirmationService,
                true);
    }

    @AfterEach
    void cleanTransactionContext() {
        TransactionSynchronizationManager.unbindResourceIfPossible(
                databaseFactory);

        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private VerifiedCheckoutPayment verifiedPayment() {
        return new VerifiedCheckoutPayment(
                "cs_test_123",
                "pay_123",
                "pi_test123",
                new BigDecimal("100.00"),
                "LKR");
    }

    private Payment initiatedPayment() {
        Payment payment = new Payment();

        payment.setId("pay_123");
        payment.setBookingId("booking_123");
        payment.setCustomerId("customer_123");
        payment.setGatewayRef("cs_test_123");
        payment.setAmount(new BigDecimal("100.00"));
        payment.setCurrency("LKR");
        payment.setCommissionRate(new BigDecimal("0.10"));
        payment.setCommissionAmount(new BigDecimal("10.00"));
        payment.setRefundedAmount(BigDecimal.ZERO);
        payment.setStatus(PaymentStatus.INITIATED);

        return payment;
    }

    private void mockPayment(Payment payment) {
        when(mongoTemplate.findById(
                "pay_123", Payment.class))
                .thenReturn(payment);
    }

    private void mockCapture(long modifiedCount) {
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class)))
                .thenReturn(UpdateResult.acknowledged(
                        modifiedCount, modifiedCount, null));
    }

    private void verifyNoCapture() {
        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class));

        verifyNoInteractions(confirmationService);
    }

    @Test
    void successfulReconciliationCapturesAndConfirms() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        assertTrue(service.finalizeVerifiedPayment(verifiedPayment()));

        var order = inOrder(
                mongoTemplate,
                confirmationService,
                transactionManager);

        order.verify(mongoTemplate).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class));

        order.verify(confirmationService)
                .confirmVerifiedPayment(payment);

        order.verify(transactionManager)
                .commit(transactionStatus);
    }

    @Test
    void alreadyCapturedPaymentIsNotCapturedAgain() {
        Payment payment = initiatedPayment();

        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setGatewayPaymentIntentId("pi_test123");
        payment.setPaidAt(Instant.now());

        mockPayment(payment);
        mockCapture(1L);

        assertFalse(service.finalizeVerifiedPayment(verifiedPayment()));

        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate, times(1)).updateFirst(
                any(Query.class),
                updateCaptor.capture(),
                eq(Payment.class));

        var updatedFields = updateCaptor.getValue()
                .getUpdateObject()
                .get("$set", org.bson.Document.class);

        assertNotNull(updatedFields);
        assertEquals(1, updatedFields.size());
        assertTrue(updatedFields.containsKey("updatedAt"));
        assertFalse(updatedFields.containsKey("status"));
        assertFalse(updatedFields.containsKey("paidAt"));
        assertFalse(updatedFields.containsKey("receiptReference"));

        verify(confirmationService)
                .confirmVerifiedPayment(payment);

        verify(transactionManager).commit(transactionStatus);
    }

    @Test
    void disabledConfirmationRejectsReconciliation() {
        var disabledService =
                new StripePaymentReconciliationTransactionService(
                        mongoTemplate,
                        transactionManager,
                        confirmationService,
                        false);

        assertThrows(IllegalStateException.class,
                () -> disabledService.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoInteractions(transactionManager);
        verifyNoCapture();
    }

    @Test
    void existingTransactionIsRejected() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoInteractions(transactionManager);
        verifyNoCapture();
    }

    @Test
    void missingPaymentIsRejected() {
        mockPayment(null);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void mismatchedSessionIsRejected() {
        Payment payment = initiatedPayment();
        payment.setGatewayRef("cs_other_123");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void mismatchedAmountIsRejected() {
        Payment payment = initiatedPayment();
        payment.setAmount(new BigDecimal("200.00"));
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void mismatchedCurrencyIsRejected() {
        Payment payment = initiatedPayment();
        payment.setCurrency("USD");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void mismatchedPaymentIntentIsRejected() {
        Payment payment = initiatedPayment();
        payment.setGatewayPaymentIntentId("pi_other123");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void activeCheckoutReservationIsRejected() {
        Payment payment = initiatedPayment();
        payment.setCheckoutReservationToken("checkout-token");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void activeRefundReservationIsRejected() {
        Payment payment = initiatedPayment();
        payment.setRefundReservationToken("refund-token");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void refundedPaymentIsRejected() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUNDED);
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void incompleteCapturedPaymentIsRejected() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.CAPTURED);
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoCapture();
    }

    @Test
    void concurrentCapturePreventsBookingConfirmation() {
        mockPayment(initiatedPayment());
        mockCapture(0L);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoInteractions(confirmationService);
        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void bookingRejectionRollsBackCaptureTransaction() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        when(confirmationService.confirmVerifiedPayment(payment))
                .thenThrow(new ResourceConflictException(
                        "INVALID_STATUS_TRANSITION",
                        "Booking cannot be confirmed"));

        var exception = assertThrows(
                StripePaymentReconciliationTransactionService
                        .BookingConfirmationRejectedException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        assertInstanceOf(
                ResourceConflictException.class,
                exception.getCause());

        assertEquals("INVALID_STATUS_TRANSITION",
                ((ResourceConflictException) exception.getCause())
                        .getErrorCode());

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void unexpectedConfirmationFailureRollsBackTransaction() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        when(confirmationService.confirmVerifiedPayment(payment))
                .thenThrow(new IllegalStateException(
                        "Temporary confirmation failure"));

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void concurrentRefundPreventsCapturedPaymentConfirmation() {
        Payment payment = initiatedPayment();

        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setGatewayPaymentIntentId("pi_test123");
        payment.setPaidAt(Instant.now());

        mockPayment(payment);
        mockCapture(0L);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verifyNoInteractions(confirmationService);
        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void capturedPaymentGuardRollsBackWhenConfirmationFails() {
        Payment payment = initiatedPayment();

        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setGatewayPaymentIntentId("pi_test123");
        payment.setPaidAt(Instant.now());

        mockPayment(payment);
        mockCapture(1L);

        when(confirmationService.confirmVerifiedPayment(payment))
                .thenThrow(new IllegalStateException(
                        "Booking confirmation failed"));

        assertThrows(IllegalStateException.class,
                () -> service.finalizeVerifiedPayment(
                        verifiedPayment()));

        verify(mongoTemplate, times(1)).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void invalidGatewayResultIsRejectedBeforeTransaction() {
        assertThrows(IllegalArgumentException.class,
                () -> service.finalizeVerifiedPayment(null));

        verifyNoInteractions(transactionManager);
        verifyNoCapture();
    }

    @Test
    void expiredPaymentCaptureAndRefundReservationCommitTogether() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        var refundService = mock(RefundTransactionService.class);
        Payment reservedPayment = initiatedPayment();
        reservedPayment.setStatus(PaymentStatus.REFUND_PENDING);
        reservedPayment.setGatewayPaymentIntentId("pi_test123");
        reservedPayment.setPaidAt(java.time.Instant.now());
        reservedPayment.setRefundReservedAt(java.time.Instant.now());
        reservedPayment.setRefundReservationToken(
                "expired-payment-refund:" + payment.getId());

        var reservation =
                new com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation(
                        PaymentStatus.CAPTURED,
                        BigDecimal.ZERO,
                        new BigDecimal("10.00"),
                        new BigDecimal("90.00"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        "provider_123",
                        true);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");
        when(operation.getPaymentId()).thenReturn(payment.getId());
        when(operation.getBookingId()).thenReturn(payment.getBookingId());
        when(operation.getIdempotencyKey()).thenReturn(
                "expired-payment-refund:" + payment.getId());
        when(operation.getAmount()).thenReturn(payment.getAmount());
        when(operation.getCurrency()).thenReturn(payment.getCurrency());
        when(operation.getGatewayPaymentReference()).thenReturn("pi_test123");
        when(operation.getReservation()).thenReturn(reservation);
        when(operation.getStatus()).thenReturn(
                com.gamagerecruiters.marketplace.modules.payment.domain
                        .RefundOperation.RefundStatus.PENDING);

        when(mongoTemplate.findById(payment.getId(), Payment.class))
                .thenReturn(payment, reservedPayment);

        when(mongoTemplate.exists(any(Query.class), eq(Payment.class)))
                .thenReturn(true);

        when(mongoTemplate.find(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(java.util.List.of(operation));

        when(refundService.reserveRefund(
                payment.getId(),
                "expired-payment-refund:" + payment.getId(),
                payment.getAmount()))
                .thenReturn(operation);

        assertSame(operation,
                service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        var order = inOrder(
                confirmationService, mongoTemplate,
                refundService, transactionManager);

        order.verify(confirmationService)
                .requireTerminalUnpaidBookingForRefund(payment);

        order.verify(mongoTemplate)
                .updateFirst(any(Query.class),
                        any(Update.class), eq(Payment.class));

        order.verify(refundService)
                .reserveRefund(
                        payment.getId(),
                        "expired-payment-refund:" + payment.getId(),
                        payment.getAmount());

        order.verify(transactionManager)
                .commit(transactionStatus);

        verify(confirmationService, never())
                .confirmVerifiedPayment(any());
    }

    @Test
    void refundReservationFailureRollsBackCapture() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        var refundService = mock(RefundTransactionService.class);

        when(refundService.reserveRefund(
                anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException(
                        "Refund reservation failed"));

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void ineligibleBookingPreventsCaptureAndRefundReservation() {
        Payment payment = initiatedPayment();
        mockPayment(payment);

        var refundService = mock(RefundTransactionService.class);

        doThrow(new IllegalStateException(
                "Booking is not expired"))
                .when(confirmationService)
                .requireTerminalUnpaidBookingForRefund(payment);

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verify(mongoTemplate, never())
                .updateFirst(any(Query.class),
                        any(Update.class), eq(Payment.class));

        verifyNoInteractions(refundService);
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void concurrentCapturePreventsRefundReservation() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(0L);

        var refundService = mock(RefundTransactionService.class);

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verifyNoInteractions(refundService);
        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void missingPersistedReservationRollsBackCapture() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        var refundService = mock(RefundTransactionService.class);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(refundService.reserveRefund(
                anyString(), anyString(), any()))
                .thenReturn(operation);

        when(mongoTemplate.findById(payment.getId(), Payment.class))
                .thenReturn(payment, (Payment) null);

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void existingOperationWithoutActiveReservationRollsBackCapture() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        Payment capturedPayment = initiatedPayment();
        capturedPayment.setStatus(PaymentStatus.CAPTURED);
        capturedPayment.setGatewayPaymentIntentId("pi_test123");
        capturedPayment.setPaidAt(java.time.Instant.now());

        var refundService = mock(RefundTransactionService.class);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");

        when(refundService.reserveRefund(
                anyString(), anyString(), any()))
                .thenReturn(operation);

        when(mongoTemplate.findById(payment.getId(), Payment.class))
                .thenReturn(payment, capturedPayment);

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void recoveryRejectsPaymentWithoutPendingRefund() {
        mockPayment(initiatedPayment());

        assertThrows(IllegalStateException.class,
                () -> service.recoverExpiredPaymentRefund("pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void recoveryRejectsMissingRefundOperation() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.recoverExpiredPaymentRefund("pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void recoveryRejectsNonPendingRefundOperation() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        mockPayment(payment);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");

        when(operation.getStatus()).thenReturn(
                com.gamagerecruiters.marketplace.modules.payment.domain
                        .RefundOperation.RefundStatus.PROCESSING);

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(operation);

        assertThrows(IllegalStateException.class,
                () -> service.recoverExpiredPaymentRefund("pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void recoversValidCommittedRefundWithoutRepeatingCapture() {
        Payment payment = initiatedPayment();

        Payment reservedPayment = initiatedPayment();
        reservedPayment.setStatus(PaymentStatus.REFUND_PENDING);
        reservedPayment.setGatewayPaymentIntentId("pi_test123");
        reservedPayment.setPaidAt(java.time.Instant.now());
        reservedPayment.setRefundReservedAt(java.time.Instant.now());
        reservedPayment.setRefundReservationToken(
                "expired-payment-refund:" + payment.getId());

        var reservation =
                new com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation(
                        PaymentStatus.CAPTURED,
                        BigDecimal.ZERO,
                        new BigDecimal("10.00"),
                        new BigDecimal("90.00"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        "provider_123",
                        true);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");
        when(operation.getPaymentId()).thenReturn(payment.getId());
        when(operation.getBookingId()).thenReturn(payment.getBookingId());
        when(operation.getIdempotencyKey()).thenReturn(
                "expired-payment-refund:" + payment.getId());
        when(operation.getAmount()).thenReturn(payment.getAmount());
        when(operation.getCurrency()).thenReturn(payment.getCurrency());
        when(operation.getGatewayPaymentReference()).thenReturn("pi_test123");
        when(operation.getReservation()).thenReturn(reservation);
        when(operation.getStatus()).thenReturn(
                com.gamagerecruiters.marketplace.modules.payment.domain
                        .RefundOperation.RefundStatus.PENDING);


        when(mongoTemplate.findById(payment.getId(), Payment.class))
                .thenReturn(reservedPayment);

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(operation);

        when(mongoTemplate.exists(any(Query.class), eq(Payment.class)))
                .thenReturn(true);

        when(mongoTemplate.find(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(java.util.List.of(operation));

        assertSame(operation,
                service.recoverExpiredPaymentRefund(payment.getId()));

        verify(confirmationService)
                .requireTerminalUnpaidBookingForRefund(reservedPayment);

        verify(mongoTemplate, never())
                .updateFirst(any(Query.class), any(Update.class), eq(Payment.class));

        verify(transactionManager).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "paymentId", "bookingId", "customerId",
            "sessionId", "paymentIntentId", "amount", "currency"
    })
    void mismatchedReservedPaymentIdentityRollsBackCapture(String field) {

        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        var refundService = mock(RefundTransactionService.class);
        Payment reservedPayment = initiatedPayment();
        reservedPayment.setStatus(PaymentStatus.REFUND_PENDING);
        reservedPayment.setGatewayPaymentIntentId("pi_test123");
        reservedPayment.setPaidAt(java.time.Instant.now());
        reservedPayment.setRefundReservedAt(java.time.Instant.now());
        reservedPayment.setRefundReservationToken(
                "expired-payment-refund:" + payment.getId());

        var reservation =
                new com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation(
                        PaymentStatus.CAPTURED,
                        BigDecimal.ZERO,
                        new BigDecimal("10.00"),
                        new BigDecimal("90.00"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        "provider_123",
                        true);

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");
        when(operation.getPaymentId()).thenReturn(payment.getId());
        when(operation.getBookingId()).thenReturn(payment.getBookingId());
        when(operation.getIdempotencyKey()).thenReturn(
                "expired-payment-refund:" + payment.getId());
        when(operation.getAmount()).thenReturn(payment.getAmount());
        when(operation.getCurrency()).thenReturn(payment.getCurrency());
        when(operation.getGatewayPaymentReference()).thenReturn("pi_test123");
        when(operation.getReservation()).thenReturn(reservation);
        when(operation.getStatus()).thenReturn(
                com.gamagerecruiters.marketplace.modules.payment.domain
                        .RefundOperation.RefundStatus.PENDING);

        when(mongoTemplate.findById(payment.getId(), Payment.class))
                .thenReturn(payment, reservedPayment);

        when(mongoTemplate.exists(any(Query.class), eq(Payment.class)))
                .thenReturn(true);

        when(mongoTemplate.find(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(java.util.List.of(operation));

        when(refundService.reserveRefund(
                payment.getId(),
                "expired-payment-refund:" + payment.getId(),
                payment.getAmount()))
                .thenReturn(operation);


        switch (field) {
            case "paymentId" ->
                    reservedPayment.setId("different_payment");

            case "bookingId" ->
                    reservedPayment.setBookingId("different_booking");

            case "customerId" ->
                    reservedPayment.setCustomerId("different_customer");

            case "sessionId" ->
                    reservedPayment.setGatewayRef("cs_test_other");

            case "paymentIntentId" ->
                    reservedPayment.setGatewayPaymentIntentId("pi_other123");

            case "amount" ->
                    reservedPayment.setAmount(new BigDecimal("200.00"));

            case "currency" ->
                    reservedPayment.setCurrency("EUR");

            default -> throw new AssertionError("Unknown identity field");
        }

        assertThrows(IllegalStateException.class,
                () -> service.reserveExpiredPaymentRefund(
                        verifiedPayment(), refundService));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());

        verify(confirmationService, never())
                .confirmVerifiedPayment(any());
    }

    /**
     * Creates a committed expired-payment refund reservation for
     * execution-time transaction validation.
     */
    private Payment prepareClaimedRefund(String operationStatus) {

        Payment payment = initiatedPayment();

        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setGatewayPaymentIntentId("pi_test123");
        payment.setPaidAt(Instant.now());
        payment.setRefundReservedAt(Instant.now());
        payment.setRefundReservationToken(
                "expired-payment-refund:pay_123");

        var operation = mock(
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class);

        when(operation.getId()).thenReturn("refund_123");
        when(operation.getPaymentId()).thenReturn("pay_123");
        when(operation.getBookingId()).thenReturn("booking_123");
        when(operation.getIdempotencyKey())
                .thenReturn("expired-payment-refund:pay_123");
        when(operation.getGatewayPaymentReference())
                .thenReturn("pi_test123");
        when(operation.getAmount())
                .thenReturn(new BigDecimal("100.00"));
        when(operation.getCurrency()).thenReturn("LKR");

        when(operation.getStatus()).thenReturn(
                com.gamagerecruiters.marketplace.modules.payment.domain
                        .RefundOperation.RefundStatus.valueOf(operationStatus));

        when(operation.getReservation()).thenReturn(
                new com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation(
                        PaymentStatus.CAPTURED,
                        BigDecimal.ZERO,
                        new BigDecimal("10.00"),
                        new BigDecimal("90.00"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        "provider_123",
                        true));

        mockPayment(payment);

        when(mongoTemplate.findById(
                "refund_123",
                com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class))
                .thenReturn(operation);

        when(mongoTemplate.exists(
                any(Query.class), eq(Payment.class)))
                .thenReturn(true);

        when(mongoTemplate.find(
                any(Query.class),
                eq(com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.class)))
                .thenReturn(java.util.List.of(operation));

        return payment;
    }

    @Test
    void validatesClaimedExpiredRefund() {

        Payment payment = prepareClaimedRefund("PROCESSING");

        assertDoesNotThrow(() ->
                service.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(confirmationService)
                .requireTerminalUnpaidBookingForRefund(payment);

        verify(transactionManager).commit(transactionStatus);

        verify(mongoTemplate, never())
                .updateFirst(any(Query.class),
                        any(Update.class), eq(Payment.class));
    }

    @Test
    void claimedRefundGuardRejectsPendingOperation() {

        prepareClaimedRefund("PENDING");

        assertThrows(IllegalStateException.class, () ->
                service.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void claimedRefundGuardRejectsMissingOperation() {

        mockPayment(initiatedPayment());

        assertThrows(IllegalStateException.class, () ->
                service.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void claimedRefundGuardRejectsIneligibleBooking() {

        Payment payment = prepareClaimedRefund("PROCESSING");

        doThrow(new IllegalStateException("Booking is not expired"))
                .when(confirmationService)
                .requireTerminalUnpaidBookingForRefund(payment);

        assertThrows(IllegalStateException.class, () ->
                service.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void claimedRefundGuardRejectsDisabledConfiguration() {

        var disabledService =
                new StripePaymentReconciliationTransactionService(
                        mongoTemplate,
                        transactionManager,
                        confirmationService,
                        false);

        assertThrows(IllegalStateException.class, () ->
                disabledService.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(transactionManager, never()).getTransaction(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void claimedRefundGuardRejectsInvalidReservationToken() {

        Payment payment = prepareClaimedRefund("PROCESSING");
        payment.setRefundReservationToken("incorrect-token");

        assertThrows(IllegalStateException.class, () ->
                service.validateClaimedExpiredRefund(
                        "refund_123", "pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(confirmationService);
    }

    @Test
    void validatesCheckoutExpiryEligibility() {
        Payment payment = initiatedPayment();
        mockPayment(payment);

        assertSame(payment,
                service.requireCheckoutExpiryEligibility("pay_123"));

        verify(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        verify(transactionManager).commit(transactionStatus);
        verify(mongoTemplate, never()).updateFirst(
                any(Query.class), any(Update.class), eq(Payment.class));

        verify(confirmationService, never())
                .confirmVerifiedPayment(any());

        verify(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        verifyNoMoreInteractions(confirmationService);
    }

    @Test
    void missingPaymentPreventsCheckoutExpiry() {
        mockPayment(null);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verifyNoInteractions(confirmationService);
        verify(transactionManager).rollback(transactionStatus);
        verifyNoCapture();
    }

    @Test
    void capturedPaymentPreventsCheckoutExpiry() {
        Payment payment = initiatedPayment();
        payment.setStatus(PaymentStatus.CAPTURED);
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verifyNoInteractions(confirmationService);
        verify(transactionManager).rollback(transactionStatus);
        verifyNoCapture();
    }

    @Test
    void activeCheckoutReservationPreventsExpiry() {
        Payment payment = initiatedPayment();
        payment.setCheckoutReservationToken("active-reservation");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void activeRefundReservationPreventsExpiry() {
        Payment payment = initiatedPayment();
        payment.setRefundReservationToken("active-refund");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void attachedPaymentIntentPreventsExpiry() {
        Payment payment = initiatedPayment();
        payment.setGatewayPaymentIntentId("pi_test123");
        mockPayment(payment);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void ineligibleBookingRollsBackCheckoutExpiryEligibility() {
        Payment payment = initiatedPayment();
        mockPayment(payment);

        doThrow(new IllegalStateException("Booking not expired"))
                .when(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verify(transactionManager).rollback(transactionStatus);
        verify(mongoTemplate, never()).updateFirst(
                any(Query.class), any(Update.class), eq(Payment.class));

        verify(confirmationService, never())
                .confirmVerifiedPayment(any());

        verify(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        verifyNoMoreInteractions(confirmationService);
    }

    @Test
    void finalizesVerifiedExpiredCheckoutAtomically() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(1L);

        service.finalizeExpiredCheckout(
                payment, expiredCheckoutSession());

        var queryCaptor =
                org.mockito.ArgumentCaptor.forClass(Query.class);

        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).updateFirst(
                queryCaptor.capture(),
                updateCaptor.capture(),
                eq(Payment.class));

        var query = queryCaptor.getValue().getQueryObject();

        assertEquals("pay_123", query.get("_id"));
        assertEquals(PaymentStatus.INITIATED, query.get("status"));
        assertEquals("cs_test_123", query.get("gatewayRef"));

        assertTrue(query.containsKey("checkoutReservationToken"));
        assertTrue(query.containsKey("refundReservationToken"));
        assertTrue(query.containsKey("gatewayPaymentIntentId"));
        assertTrue(query.containsKey("paidAt"));

        assertNull(query.get("checkoutReservationToken"));
        assertNull(query.get("refundReservationToken"));
        assertNull(query.get("gatewayPaymentIntentId"));
        assertNull(query.get("paidAt"));

        var update = updateCaptor.getValue().getUpdateObject();
        var fields = (org.bson.Document) update.get("$set");

        assertEquals(PaymentStatus.FAILED, fields.get("status"));
        assertTrue(fields.containsKey("updatedAt"));
        assertEquals(2, fields.size());
        assertFalse(update.containsKey("$unset"));

        verify(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        verify(transactionManager).commit(transactionStatus);
    }

    @Test
    void concurrentPaymentChangePreventsExpiryFinalization() {
        Payment expected = initiatedPayment();
        Payment current = initiatedPayment();
        current.setGatewayRef("cs_other");

        mockPayment(current);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeExpiredCheckout(
                        expected, expiredCheckoutSession()));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void concurrentCapturePreventsExpiryFinalization() {
        Payment expected = initiatedPayment();
        Payment current = initiatedPayment();
        current.setStatus(PaymentStatus.CAPTURED);

        mockPayment(current);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeExpiredCheckout(
                        expected, expiredCheckoutSession()));

        verifyNoCapture();
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void conditionalExpiryUpdateFailureRollsBack() {
        Payment payment = initiatedPayment();
        mockPayment(payment);
        mockCapture(0L);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeExpiredCheckout(
                        payment, expiredCheckoutSession()));

        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void paidSessionCannotFinalizeCheckoutFailure() {
        Payment payment = initiatedPayment();

        var session = new RecoveredCheckoutSession(
                "cs_test_123", null, "expired", "paid");

        assertThrows(IllegalStateException.class,
                () -> service.finalizeExpiredCheckout(payment, session));

        verify(transactionManager, never()).getTransaction(any());
        verifyNoCapture();
    }

    @Test
    void bookingEligibilityIsRecheckedBeforeExpiryUpdate() {
        Payment payment = initiatedPayment();
        mockPayment(payment);

        doThrow(new IllegalStateException("Booking not eligible"))
                .when(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeExpiredCheckout(
                        payment, expiredCheckoutSession()));

        verify(mongoTemplate, never()).updateFirst(
                any(Query.class), any(Update.class), eq(Payment.class));

        verify(confirmationService, never())
                .confirmVerifiedPayment(any());

        verify(confirmationService)
                .requireTerminalUnpaidBookingForCheckout(payment);

        verifyNoMoreInteractions(confirmationService);
        verify(transactionManager).rollback(transactionStatus);
    }

    @Test
    void disabledConfigurationPreventsCheckoutExpiryTransaction() {
        var disabledService =
                new StripePaymentReconciliationTransactionService(
                        mongoTemplate, transactionManager,
                        confirmationService, false);

        assertThrows(IllegalStateException.class,
                () -> disabledService.requireCheckoutExpiryEligibility(
                        "pay_123"));

        verify(transactionManager, never()).getTransaction(any());
        verifyNoCapture();
    }

    @Test
    void existingTransactionPreventsCheckoutExpiryEligibility() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class,
                () -> service.requireCheckoutExpiryEligibility("pay_123"));

        verify(transactionManager, never()).getTransaction(any());
        verifyNoCapture();
    }

    private RecoveredCheckoutSession expiredCheckoutSession() {
        return new RecoveredCheckoutSession(
                "cs_test_123", null, "expired", "unpaid");
    }
}