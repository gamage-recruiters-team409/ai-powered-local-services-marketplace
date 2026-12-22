package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingResult;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingStatus;

class BookingCancellationEarningsServiceTest {
    private final PaymentCaptureEvidenceResolver recurringCaptureEvidence = mock(PaymentCaptureEvidenceResolver.class);
    @Test
    void recognizesRecurringCancellationWithVerifiedParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenReturn("pi_test");
        recognizesFullProviderEntitlementForZeroRefund();
        verify(recurringCaptureEvidence).resolvePaymentIntent(payment);
    }

    @Test
    void rejectsRecurringCancellationWithInvalidParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenThrow(new IllegalStateException("Invalid parent"));
        assertThrows(IllegalStateException.class, () -> service.recognizeRetainedEarnings(BOOKING_ID));
        verify(recurringCaptureEvidence).resolvePaymentIntent(payment);
        verifyNoInteractions(recognitionService);
    }


    private static final String BOOKING_ID = "booking-001";
    private static final String PAYMENT_ID = "payment-001";
    private static final String CUSTOMER_ID = "customer-001";
    private static final String PROVIDER_ID = "provider-001";

    private static final BigDecimal AMOUNT = money("10000");
    private static final BigDecimal COMMISSION = money("1000");
    private static final BigDecimal ZERO = money("0");

    private static final Instant TIME = Instant.parse("2026-11-30T10:00:00Z");

    private BookingCancellationSettlementRepository repository;
    private PaymentPersistenceService paymentPersistenceService;
    private BookingFacade bookingFacade;
    private BookingCancellationRefundProcessor refundProcessor;
    private EarningsRecognitionTransactionService recognitionService;

    private BookingCancellationEarningsService service;

    private Payment payment;

    @BeforeEach
    void setUp() {

        repository = mock(BookingCancellationSettlementRepository.class);

        paymentPersistenceService = mock(PaymentPersistenceService.class);

        bookingFacade = mock(BookingFacade.class);

        refundProcessor = mock(BookingCancellationRefundProcessor.class);

        recognitionService = mock(EarningsRecognitionTransactionService.class);

        service = new BookingCancellationEarningsService(
                recurringCaptureEvidence,
                repository,
                paymentPersistenceService,
                bookingFacade,
                refundProcessor,
                recognitionService);

        payment = mock(Payment.class);

        when(payment.getId()).thenReturn(PAYMENT_ID);
        when(payment.getBookingId()).thenReturn(BOOKING_ID);
        when(payment.getCustomerId()).thenReturn(CUSTOMER_ID);
        when(payment.getCurrency()).thenReturn("LKR");
        when(payment.getAmount()).thenReturn(AMOUNT);
        when(payment.getCommissionAmount()).thenReturn(COMMISSION);
        when(payment.getRefundedAmount()).thenReturn(ZERO);
        when(payment.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(payment.getPaidAt()).thenReturn(TIME.minusSeconds(3600));
        when(payment.getGatewayPaymentIntentId()).thenReturn("pi_test");

        when(paymentPersistenceService.findPaymentById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        CUSTOMER_ID,
                        PROVIDER_ID,
                        BookingStatus.CANCELLED_BY_CUSTOMER));

        configureSettlement(0);

        when(recognitionService.recognizeAtomically(
                same(payment),
                any(EarningsLedgerEntry.class)))
                .thenAnswer(invocation -> {

                    EarningsLedgerEntry entry = invocation.getArgument(1);

                    EarningsLedgerEntry committed = entry.copyForAppend();

                    committed.setSequenceNumber(1L);

                    return committed;
                });
    }

    @Test
    void recognizesFullProviderEntitlementForZeroRefund() {

        EarningsLedgerEntry entry = service
                .recognizeRetainedEarnings(BOOKING_ID)
                .orElseThrow();

        assertEquals(money("9000"), entry.getAmount());
        assertEquals("earning-pending:" + PAYMENT_ID,
                entry.getEventKey());

        assertEquals(PAYMENT_ID, entry.getPaymentId());
        assertEquals(BOOKING_ID, entry.getBookingId());
        assertEquals(PROVIDER_ID, entry.getProviderId());
        assertEquals("LKR", entry.getCurrency());

        assertEquals(
                EarningsLedgerEventType.EARNING_PENDING,
                entry.getEventType());

        verify(recognitionService).recognizeAtomically(
                same(payment),
                any(EarningsLedgerEntry.class));
    }

    @Test
    void recognizesProportionalProviderEntitlementForPartialRefund() {

        configureSettlement(50);

        EarningsLedgerEntry entry = service
                .recognizeRetainedEarnings(BOOKING_ID)
                .orElseThrow();

        assertEquals(money("4500"), entry.getAmount());
    }

    @Test
    void fullRefundCreatesNoEarningsEvent() {

        configureSettlement(100);

        assertTrue(service
                .recognizeRetainedEarnings(BOOKING_ID)
                .isEmpty());

        verifyNoInteractions(recognitionService);
    }

    @Test
    void zeroProviderEntitlementCreatesNoEarningsEvent() {

        configureSettlement(0, AMOUNT);

        assertTrue(service
                .recognizeRetainedEarnings(BOOKING_ID)
                .isEmpty());

        verifyNoInteractions(recognitionService);
    }

    @Test
    void preservesDeterministicEventKeyAcrossRetries() {

        EarningsLedgerEntry first = service
                .recognizeRetainedEarnings(BOOKING_ID)
                .orElseThrow();

        EarningsLedgerEntry second = service
                .recognizeRetainedEarnings(BOOKING_ID)
                .orElseThrow();

        assertEquals(first.getEventKey(), second.getEventKey());
        assertEquals(first.getAmount(), second.getAmount());
    }

    @Test
    void rejectsPendingRefund() {

        configureSettlement(50);

        configureRefundResult(RefundProcessingStatus.PENDING);

        assertRejected();
    }

    @Test
    void rejectsRefundRequiringReconciliation() {

        configureSettlement(50);

        configureRefundResult(
                RefundProcessingStatus.REQUIRES_RECONCILIATION);

        assertRejected();
    }

    @Test
    void rejectsFailedRefund() {

        configureSettlement(50);

        configureRefundResult(RefundProcessingStatus.FAILED);

        assertRejected();
    }

    @Test
    void rejectsUnexpectedRefundOutcomeForZeroRefund() {

        configureRefundResult(RefundProcessingStatus.SUCCEEDED);

        assertRejected();
    }

    @Test
    void rejectsMissingSettlement() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertRejected();
    }

    @Test
    void rejectsSettlementNotProcessing() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(
                        newSettlement(0, COMMISSION)));

        assertRejected();
    }

    @Test
    void rejectsMissingPayment() {

        when(paymentPersistenceService.findPaymentById(PAYMENT_ID))
                .thenReturn(Optional.empty());

        assertRejected();
    }

    @Test
    void rejectsMismatchedPaymentId() {

        when(payment.getId()).thenReturn("different-payment");

        assertRejected();
    }

    @Test
    void rejectsMismatchedPaymentBooking() {

        when(payment.getBookingId()).thenReturn("different-booking");

        assertRejected();
    }

    @Test
    void rejectsMismatchedPaymentCustomer() {

        when(payment.getCustomerId()).thenReturn("different-customer");

        assertRejected();
    }

    @Test
    void rejectsUnsupportedPaymentCurrency() {

        when(payment.getCurrency()).thenReturn("USD");

        assertRejected();
    }

    @Test
    void rejectsChangedCapturedAmount() {

        when(payment.getAmount()).thenReturn(money("11000"));

        assertRejected();
    }

    @Test
    void rejectsChangedCommissionSnapshot() {

        when(payment.getCommissionAmount())
                .thenReturn(money("1500"));

        assertRejected();
    }

    @Test
    void rejectsMissingVerifiedCaptureTime() {

        when(payment.getPaidAt()).thenReturn(null);

        assertRejected();
    }

    @Test
    void rejectsPaymentCapturedAfterCancellation() {

        when(payment.getPaidAt())
                .thenReturn(TIME.plusSeconds(1));

        assertRejected();
    }

    @Test
    void rejectsMissingGatewayPaymentReference() {

        when(payment.getGatewayPaymentIntentId())
                .thenReturn(null);

        assertRejected();
    }

    @Test
    void rejectsActiveRefundReservation() {

        when(payment.getRefundReservationToken())
                .thenReturn("refund-token");

        assertRejected();
    }

    @Test
    void rejectsActiveCheckoutReservation() {

        when(payment.getCheckoutReservationToken())
                .thenReturn("checkout-token");

        assertRejected();
    }

    @Test
    void rejectsIncorrectRefundedAmount() {

        configureSettlement(50);

        when(payment.getRefundedAmount())
                .thenReturn(money("4000"));

        assertRejected();
    }

    @Test
    void rejectsUncapturedPayment() {

        when(payment.getStatus())
                .thenReturn(PaymentStatus.INITIATED);

        assertRejected();
    }

    @Test
    void rejectsPartialRefundWithoutMatchingPaymentStatus() {

        configureSettlement(50);

        when(payment.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        assertRejected();
    }

    @Test
    void rejectsMismatchedBookingCustomer() {

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        "different-customer",
                        PROVIDER_ID,
                        BookingStatus.CANCELLED_BY_CUSTOMER));

        assertRejected();
    }

    @Test
    void rejectsMismatchedBookingProvider() {

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        CUSTOMER_ID,
                        "different-provider",
                        BookingStatus.CANCELLED_BY_CUSTOMER));

        assertRejected();
    }

    @Test
    void rejectsNonCancelledBooking() {

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        CUSTOMER_ID,
                        PROVIDER_ID,
                        BookingStatus.COMPLETED));

        assertRejected();
    }

    @Test
    void rejectsProviderCancelledBookingForRetainedEarnings() {

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        CUSTOMER_ID,
                        PROVIDER_ID,
                        BookingStatus.CANCELLED_BY_PROVIDER));

        assertRejected();
    }

    @Test
    void rejectsInvalidCommittedEarningsAmount() {

        EarningsLedgerEntry invalid = mock(EarningsLedgerEntry.class);

        when(invalid.getEventKey())
                .thenReturn("earning-pending:" + PAYMENT_ID);

        when(invalid.getPaymentId()).thenReturn(PAYMENT_ID);
        when(invalid.getBookingId()).thenReturn(BOOKING_ID);
        when(invalid.getProviderId()).thenReturn(PROVIDER_ID);
        when(invalid.getCurrency()).thenReturn("LKR");

        when(invalid.getEventType())
                .thenReturn(EarningsLedgerEventType.EARNING_PENDING);

        when(invalid.getSequenceNumber()).thenReturn(1L);
        when(invalid.getAmount()).thenReturn(money("8000"));

        doReturn(invalid)
                .when(recognitionService)
                .recognizeAtomically(
                        same(payment),
                        any(EarningsLedgerEntry.class));

        assertThrows(
                IllegalStateException.class,
                () -> service.recognizeRetainedEarnings(BOOKING_ID));
    }

    @Test
    void propagatesAtomicRecognitionFailure() {

        doThrow(new IllegalStateException("Transaction failed"))
                .when(recognitionService)
                .recognizeAtomically(
                        same(payment),
                        any(EarningsLedgerEntry.class));

        assertThrows(
                IllegalStateException.class,
                () -> service.recognizeRetainedEarnings(BOOKING_ID));
    }

    @Test
    void rejectsBlankBookingId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.recognizeRetainedEarnings(" "));

        verifyNoInteractions(recognitionService);
    }

    @Test
    void rejectsNonNormalizedBookingId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.recognizeRetainedEarnings(
                        " booking-001 "));

        verifyNoInteractions(recognitionService);
    }

    private void assertRejected() {

        assertThrows(
                IllegalStateException.class,
                () -> service.recognizeRetainedEarnings(BOOKING_ID));

        verifyNoInteractions(recognitionService);
    }

    private void configureSettlement(int refundPercent) {

        configureSettlement(refundPercent, COMMISSION);
    }

    private void configureSettlement(
            int refundPercent,
            BigDecimal commission) {

        BookingCancellationSettlement settlement = newSettlement(refundPercent, commission);

        settlement.markProcessing(TIME.plusSeconds(1));

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement));

        when(payment.getCommissionAmount())
                .thenReturn(commission);

        when(payment.getRefundedAmount())
                .thenReturn(settlement.getRefundAmount());

        when(payment.getStatus()).thenReturn(
                refundPercent == 100
                        ? PaymentStatus.REFUNDED
                        : refundPercent == 50
                                ? PaymentStatus.PARTIALLY_REFUNDED
                                : PaymentStatus.CAPTURED);

        configureRefundResult(
                refundPercent == 0
                        ? RefundProcessingStatus.NOT_REQUIRED
                        : RefundProcessingStatus.SUCCEEDED);
    }

    private void configureRefundResult(
            RefundProcessingStatus status) {

        when(refundProcessor.processRefund(
                any(BookingCancellationSettlement.class)))
                .thenReturn(new RefundProcessingResult(
                        status,
                        status == RefundProcessingStatus.NOT_REQUIRED
                                ? null
                                : "refund-001"));
    }

    private BookingCancellationSettlement newSettlement(
            int refundPercent,
            BigDecimal commission) {

        BigDecimal refundAmount = AMOUNT
                .multiply(BigDecimal.valueOf(refundPercent))
                .divide(BigDecimal.valueOf(100))
                .setScale(2);

        return new BookingCancellationSettlement(
                BOOKING_ID,
                "cancel-" + BOOKING_ID,
                PAYMENT_ID,
                CUSTOMER_ID,
                PROVIDER_ID,
                "LKR",
                BookingParty.CUSTOMER,
                TIME,
                AMOUNT,
                commission,
                refundPercent,
                refundAmount,
                0,
                ZERO,
                TIME);
    }

    private BookingParticipants participants(
            String customerId,
            String providerId,
            BookingStatus status) {

        return new BookingParticipants(
                BOOKING_ID,
                null,
                "listing-001",
                customerId,
                providerId,
                status,
                TIME.plusSeconds(3600),
                TIME.plusSeconds(7200));
    }

    private static BigDecimal money(String value) {

        return new BigDecimal(value).setScale(2);
    }
}