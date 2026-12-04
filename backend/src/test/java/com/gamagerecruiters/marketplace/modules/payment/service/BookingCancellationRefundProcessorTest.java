package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingStatus;

class BookingCancellationRefundProcessorTest {
    private final PaymentCaptureEvidenceResolver recurringCaptureEvidence = mock(PaymentCaptureEvidenceResolver.class);
    @Test
    void executesRecurringRefundWithVerifiedParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenReturn("pi_test");
        executesNewFullRefund();
        verify(recurringCaptureEvidence, atLeastOnce()).resolvePaymentIntent(payment);
    }

    @Test
    void rejectsRecurringRefundWithInvalidParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenThrow(new IllegalStateException("Invalid parent"));
        assertThrows(IllegalStateException.class, () -> processor.processRefund(settlement(100)));
        verify(recurringCaptureEvidence, atLeastOnce()).resolvePaymentIntent(payment);
        verifyNoInteractions(refundExecutionService);
    }


    private static final String KEY = "cancellation-refund:booking-001";

    private static final BigDecimal AMOUNT = money("10000");
    private static final BigDecimal COMMISSION = money("1000");
    private static final BigDecimal ZERO = money("0");

    private static final Instant TIME = Instant.parse("2026-11-30T10:00:00Z");

    private RefundOperationRepository refundRepository;
    private RefundExecutionService refundExecutionService;
    private PaymentPersistenceService paymentPersistenceService;

    private BookingCancellationRefundProcessor processor;

    private Payment payment;

    @BeforeEach
    void setUp() {

        refundRepository = mock(RefundOperationRepository.class);

        refundExecutionService = mock(RefundExecutionService.class);

        paymentPersistenceService = mock(PaymentPersistenceService.class);

        processor = new BookingCancellationRefundProcessor(
                recurringCaptureEvidence,
                refundRepository,
                refundExecutionService,
                paymentPersistenceService);

        payment = mock(Payment.class);

        when(payment.getId()).thenReturn("payment-001");
        when(payment.getBookingId()).thenReturn("booking-001");
        when(payment.getCustomerId()).thenReturn("customer-001");
        when(payment.getCurrency()).thenReturn("LKR");
        when(payment.getAmount()).thenReturn(AMOUNT);
        when(payment.getCommissionAmount()).thenReturn(COMMISSION);
        when(payment.getRefundedAmount()).thenReturn(ZERO);
        when(payment.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(payment.getPaidAt()).thenReturn(TIME.minusSeconds(3600));
        when(payment.getGatewayPaymentIntentId()).thenReturn("pi_test");

        when(paymentPersistenceService.findPaymentById("payment-001"))
                .thenReturn(Optional.of(payment));

        when(refundRepository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty());
    }

    @Test
    void zeroRefundDoesNotCallGateway() {

        var result = processor.processRefund(settlement(0));

        assertEquals(
                RefundProcessingStatus.NOT_REQUIRED,
                result.status());

        assertNull(result.refundOperationId());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void executesNewFullRefund() {

        RefundOperation operation = operation(
                RefundOperation.RefundStatus.SUCCEEDED, AMOUNT);

        when(refundRepository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(operation));

        when(payment.getStatus())
                .thenReturn(PaymentStatus.CAPTURED)
                .thenReturn(PaymentStatus.REFUNDED);

        when(payment.getRefundedAmount())
                .thenReturn(ZERO)
                .thenReturn(AMOUNT);

        var result = processor.processRefund(settlement(100));

        assertEquals(
                RefundProcessingStatus.SUCCEEDED,
                result.status());

        assertEquals("refund-001", result.refundOperationId());

        verify(refundExecutionService).executeRefund(
                "payment-001", KEY, AMOUNT);
    }

    @Test
    void executesNewPartialRefund() {

        BigDecimal refund = money("5000");

        RefundOperation operation = operation(
                RefundOperation.RefundStatus.SUCCEEDED, refund);

        when(refundRepository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(operation));

        when(payment.getStatus())
                .thenReturn(PaymentStatus.CAPTURED)
                .thenReturn(PaymentStatus.PARTIALLY_REFUNDED);

        when(payment.getRefundedAmount())
                .thenReturn(ZERO)
                .thenReturn(refund);

        var result = processor.processRefund(settlement(50));

        assertEquals(
                RefundProcessingStatus.SUCCEEDED,
                result.status());

        verify(refundExecutionService).executeRefund(
                "payment-001", KEY, refund);
    }

    @Test
    void existingSuccessfulRefundIsNotExecutedAgain() {

        configureSuccessfulRefund(AMOUNT, PaymentStatus.REFUNDED);

        var result = processor.processRefund(settlement(100));

        assertEquals(
                RefundProcessingStatus.SUCCEEDED,
                result.status());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void existingPartialRefundIsNotExecutedAgain() {

        configureSuccessfulRefund(
                money("5000"),
                PaymentStatus.PARTIALLY_REFUNDED);

        assertEquals(
                RefundProcessingStatus.SUCCEEDED,
                processor.processRefund(settlement(50)).status());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void resumesExistingPendingRefund() {

        RefundOperation pending = operation(
                RefundOperation.RefundStatus.PENDING, AMOUNT);

        when(refundRepository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.of(pending));

        var result = processor.processRefund(settlement(100));

        assertEquals(
                RefundProcessingStatus.PENDING,
                result.status());

        verify(refundExecutionService).executeRefund(
                "payment-001", KEY, AMOUNT);
    }

    @Test
    void processingRefundIsNotExecutedAgain() {

        configureOperation(
                RefundOperation.RefundStatus.PROCESSING, AMOUNT);

        assertEquals(
                RefundProcessingStatus.PENDING,
                processor.processRefund(settlement(100)).status());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void reconciliationRequiredDoesNotExecuteDuplicateRefund() {

        configureOperation(
                RefundOperation.RefundStatus.REQUIRES_RECONCILIATION,
                AMOUNT);

        assertEquals(
                RefundProcessingStatus.REQUIRES_RECONCILIATION,
                processor.processRefund(settlement(100)).status());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void failedRefundIsNotReportedAsSuccessful() {

        configureOperation(
                RefundOperation.RefundStatus.FAILED, AMOUNT);

        assertEquals(
                RefundProcessingStatus.FAILED,
                processor.processRefund(settlement(100)).status());

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMissingPayment() {

        when(paymentPersistenceService.findPaymentById("payment-001"))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMissingCaptureTimestamp() {

        when(payment.getPaidAt()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMissingGatewayPaymentReference() {

        when(payment.getGatewayPaymentIntentId()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMismatchedPaymentCustomer() {

        when(payment.getCustomerId()).thenReturn("other-customer");

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMismatchedPaymentAmount() {

        when(payment.getAmount()).thenReturn(money("9000"));

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsMismatchedCommissionSnapshot() {

        when(payment.getCommissionAmount()).thenReturn(money("2000"));

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsActiveRefundReservationForNewRefund() {

        when(payment.getRefundReservationToken())
                .thenReturn("active-reservation");

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsActiveCheckoutReservation() {

        when(payment.getCheckoutReservationToken())
                .thenReturn("active-checkout");

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsPreviouslyRefundedPaymentWithoutMatchingOperation() {

        when(payment.getStatus())
                .thenReturn(PaymentStatus.PARTIALLY_REFUNDED);

        when(payment.getRefundedAmount())
                .thenReturn(money("1000"));

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsUnexpectedOperationForZeroRefund() {

        configureOperation(
                RefundOperation.RefundStatus.PENDING, AMOUNT);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(0)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsConflictingRefundAmount() {

        configureOperation(
                RefundOperation.RefundStatus.PENDING, money("5000"));

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsConflictingRefundPaymentIdentity() {

        RefundOperation operation = configureOperation(
                RefundOperation.RefundStatus.PENDING, AMOUNT);

        when(operation.getPaymentId()).thenReturn("other-payment");

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsDisputeRefundOperation() {

        RefundOperation operation = configureOperation(
                RefundOperation.RefundStatus.PENDING, AMOUNT);

        when(operation.getDisputeId()).thenReturn("dispute-001");

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsRefundWithoutReservationEvidence() {

        RefundOperation operation = configureOperation(
                RefundOperation.RefundStatus.PENDING, AMOUNT);

        when(operation.getReservation()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsSuccessfulRefundWithoutGatewayReference() {

        RefundOperation operation = configureSuccessfulRefund(
                AMOUNT, PaymentStatus.REFUNDED);

        when(operation.getGatewayRefundReference()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verifyNoInteractions(refundExecutionService);
    }

    @Test
    void rejectsSuccessfulRefundWithoutCompletionTimestamp() {

        RefundOperation operation = configureSuccessfulRefund(
                AMOUNT, PaymentStatus.REFUNDED);

        when(operation.getCompletedAt()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));
    }

    @Test
    void rejectsSuccessfulOperationWithoutMatchingPaymentStatus() {

        configureOperation(
                RefundOperation.RefundStatus.SUCCEEDED, AMOUNT);

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));
    }

    @Test
    void rejectsSuccessfulOperationWithIncorrectRefundedAmount() {

        configureSuccessfulRefund(AMOUNT, PaymentStatus.REFUNDED);

        when(payment.getRefundedAmount()).thenReturn(money("5000"));

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));
    }

    @Test
    void rejectsMissingPersistedOperationAfterExecution() {

        assertThrows(IllegalStateException.class,
                () -> processor.processRefund(settlement(100)));

        verify(refundExecutionService).executeRefund(
                "payment-001", KEY, AMOUNT);
    }

    @Test
    void rejectsNullSettlement() {

        assertThrows(NullPointerException.class,
                () -> processor.processRefund(null));

        verifyNoInteractions(refundExecutionService);
    }

    private RefundOperation configureOperation(
            RefundOperation.RefundStatus status,
            BigDecimal amount) {

        RefundOperation operation = operation(status, amount);

        when(refundRepository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.of(operation));

        return operation;
    }

    private RefundOperation configureSuccessfulRefund(
            BigDecimal amount,
            PaymentStatus status) {

        RefundOperation operation = configureOperation(
                RefundOperation.RefundStatus.SUCCEEDED, amount);

        when(payment.getStatus()).thenReturn(status);
        when(payment.getRefundedAmount()).thenReturn(amount);

        return operation;
    }

    private RefundOperation operation(
            RefundOperation.RefundStatus status,
            BigDecimal amount) {

        RefundOperation operation = mock(RefundOperation.class);

        RefundReservation reservation = mock(RefundReservation.class);

        when(reservation.providerId()).thenReturn("provider-001");

        when(operation.getId()).thenReturn("refund-001");
        when(operation.getIdempotencyKey()).thenReturn(KEY);
        when(operation.getPaymentId()).thenReturn("payment-001");
        when(operation.getBookingId()).thenReturn("booking-001");
        when(operation.getCurrency()).thenReturn("LKR");
        when(operation.getAmount()).thenReturn(amount);
        when(operation.getStatus()).thenReturn(status);
        when(operation.getReservation()).thenReturn(reservation);
        when(operation.getGatewayPaymentReference()).thenReturn("pi_test");

        if (status == RefundOperation.RefundStatus.SUCCEEDED) {

            when(operation.getGatewayRefundReference())
                    .thenReturn("re_test");

            when(operation.getCompletedAt()).thenReturn(TIME);
        }

        return operation;
    }

    private BookingCancellationSettlement settlement(int percent) {

        BigDecimal refund = AMOUNT
                .multiply(BigDecimal.valueOf(percent))
                .divide(BigDecimal.valueOf(100))
                .setScale(2);

        return new BookingCancellationSettlement(
                "booking-001",
                "cancel-booking-001",
                "payment-001",
                "customer-001",
                "provider-001",
                "LKR",
                BookingParty.CUSTOMER,
                TIME,
                AMOUNT,
                COMMISSION,
                percent,
                refund,
                0,
                ZERO,
                TIME.plusSeconds(60));
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value).setScale(2);
    }
}