package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

class BookingCancellationEligibilityServiceTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String PAYMENT_ID = "payment-001";
    private static final String CUSTOMER_ID = "customer-001";
    private static final String PROVIDER_ID = "provider-001";

    private static final BigDecimal AMOUNT = money("10000");
    private static final BigDecimal COMMISSION = money("1000");
    private static final BigDecimal ZERO = money("0");

    private static final Instant CANCELLED_AT = Instant.parse("2026-11-25T10:00:00Z");

    private static final Instant COMPLETED_AT = CANCELLED_AT.plusSeconds(60);

    private static final Instant MATURED_AT = COMPLETED_AT.plus(Duration.ofHours(72));

    private BookingCancellationSettlementRepository repository;
    private BookingCancellationEligibilityService service;

    @BeforeEach
    void setUp() {

        repository = mock(
                BookingCancellationSettlementRepository.class);

        service = new BookingCancellationEligibilityService(
                repository);
    }

    @Test
    void calculatesHalfRefundProviderEntitlement() {

        configureCompleted(BookingParty.CUSTOMER, 50, 0, COMMISSION);

        var result = evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("5000"),
                MATURED_AT).orElseThrow();

        assertEquals(money("4500"), result.providerEntitlement());
        assertEquals(MATURED_AT, result.eligibleAt());
        assertTrue(result.isMatured(MATURED_AT));
    }

    @Test
    void calculatesZeroRefundProviderEntitlement() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        var result = evaluate(
                PaymentStatus.CAPTURED,
                ZERO,
                MATURED_AT).orElseThrow();

        assertEquals(money("9000"), result.providerEntitlement());
    }

    @Test
    void doesNotMatureBeforeSeventyTwoHours() {

        configureCompleted(BookingParty.CUSTOMER, 50, 0, COMMISSION);

        Instant now = MATURED_AT.minusSeconds(1);

        var result = evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("5000"),
                now).orElseThrow();

        assertFalse(result.isMatured(now));
    }

    @Test
    void maturesExactlyAtBoundary() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        var result = evaluate(
                PaymentStatus.CAPTURED,
                ZERO,
                MATURED_AT).orElseThrow();

        assertTrue(result.isMatured(MATURED_AT));
    }

    @Test
    void remainsMatureAfterBoundary() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        Instant now = MATURED_AT.plusSeconds(1);

        var result = evaluate(
                PaymentStatus.CAPTURED,
                ZERO,
                now).orElseThrow();

        assertTrue(result.isMatured(now));
    }

    @Test
    void excludesCustomerFullRefund() {

        configureCompleted(BookingParty.CUSTOMER, 100, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.REFUNDED,
                AMOUNT,
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesProviderCancellation() {

        configureCompleted(BookingParty.PROVIDER, 100, 30, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.REFUNDED,
                AMOUNT,
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesMissingSettlement() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertTrue(evaluate(
                PaymentStatus.CAPTURED,
                ZERO,
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesPendingSettlement() {

        configure(settlement(
                BookingParty.CUSTOMER, 50, 0, COMMISSION));

        assertTrue(evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("5000"),
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesProcessingSettlement() {

        var settlement = settlement(
                BookingParty.CUSTOMER, 50, 0, COMMISSION);

        settlement.markProcessing(CANCELLED_AT.plusSeconds(1));

        configure(settlement);

        assertTrue(evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("5000"),
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesRefundPendingSettlement() {

        var settlement = settlement(
                BookingParty.CUSTOMER, 50, 0, COMMISSION);

        settlement.markProcessing(CANCELLED_AT.plusSeconds(1));
        settlement.markRefundPending(
                "refund-001", CANCELLED_AT.plusSeconds(2));

        configure(settlement);

        assertTrue(evaluate(
                PaymentStatus.REFUND_PENDING,
                ZERO,
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesAdditionalRefunds() {

        configureCompleted(BookingParty.CUSTOMER, 50, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("6000"),
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesIncompleteRefundAmount() {

        configureCompleted(BookingParty.CUSTOMER, 50, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                money("4000"),
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesUnresolvedPaymentRefundStatus() {

        configureCompleted(BookingParty.CUSTOMER, 50, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.REFUND_PENDING,
                money("5000"),
                MATURED_AT).isEmpty());
    }

    @Test
    void excludesFailedPayment() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.FAILED,
                ZERO,
                MATURED_AT).isEmpty());
    }

    @Test
    void acceptsReleasedZeroRefundPayment() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertTrue(evaluate(
                PaymentStatus.RELEASED,
                ZERO,
                MATURED_AT).isPresent());
    }

    @Test
    void rejectsPaymentIdentityMismatch() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> service.evaluate(
                BOOKING_ID, "other-payment",
                CUSTOMER_ID, PROVIDER_ID, "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT, COMMISSION, ZERO, MATURED_AT));
    }

    @Test
    void rejectsCustomerIdentityMismatch() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                "other-customer", PROVIDER_ID, "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT, COMMISSION, ZERO, MATURED_AT));
    }

    @Test
    void rejectsProviderIdentityMismatch() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                CUSTOMER_ID, "other-provider", "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT, COMMISSION, ZERO, MATURED_AT));
    }

    @Test
    void rejectsCapturedAmountMismatch() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                CUSTOMER_ID, PROVIDER_ID, "LKR",
                PaymentStatus.CAPTURED,
                money("12000"), COMMISSION, ZERO, MATURED_AT));
    }

    @Test
    void rejectsCommissionMismatch() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                CUSTOMER_ID, PROVIDER_ID, "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT, money("1200"), ZERO, MATURED_AT));
    }

    @Test
    void rejectsFutureSettlementCompletion() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, COMMISSION);

        assertThrows(IllegalStateException.class, () -> evaluate(
                PaymentStatus.CAPTURED,
                ZERO,
                COMPLETED_AT.minusSeconds(1)));
    }

    @Test
    void excludesUnsupportedCurrency() {

        assertTrue(service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                CUSTOMER_ID, PROVIDER_ID, "USD",
                PaymentStatus.CAPTURED,
                AMOUNT, COMMISSION, ZERO, MATURED_AT).isEmpty());

        verifyNoInteractions(repository);
    }

    @Test
    void excludesZeroProviderEntitlement() {

        configureCompleted(BookingParty.CUSTOMER, 0, 0, AMOUNT);

        assertTrue(service.evaluate(
                BOOKING_ID, PAYMENT_ID,
                CUSTOMER_ID, PROVIDER_ID, "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT, AMOUNT, ZERO, MATURED_AT).isEmpty());
    }

    @Test
    void rejectsNegativeRefundAmount() {

        assertThrows(IllegalArgumentException.class, () -> evaluate(
                PaymentStatus.CAPTURED,
                money("-1"),
                MATURED_AT));
    }

    @Test
    void rejectsInvalidMoneyPrecision() {

        assertThrows(IllegalArgumentException.class, () -> evaluate(
                PaymentStatus.PARTIALLY_REFUNDED,
                new BigDecimal("5000.001"),
                MATURED_AT));
    }

    @Test
    void rejectsRefundAboveCapturedAmount() {

        assertThrows(IllegalStateException.class, () -> evaluate(
                PaymentStatus.REFUNDED,
                money("11000"),
                MATURED_AT));
    }

    @Test
    void rejectsMissingPaymentStatus() {

        assertThrows(NullPointerException.class, () -> evaluate(null, ZERO, MATURED_AT));
    }

    @Test
    void rejectsMissingCurrentTime() {

        assertThrows(NullPointerException.class, () -> evaluate(PaymentStatus.CAPTURED, ZERO, null));
    }

    private Optional<BookingCancellationEligibilityService.CancellationEligibility> evaluate(
            PaymentStatus status,
            BigDecimal refundedAmount,
            Instant now) {

        return service.evaluate(
                BOOKING_ID,
                PAYMENT_ID,
                CUSTOMER_ID,
                PROVIDER_ID,
                "LKR",
                status,
                AMOUNT,
                COMMISSION,
                refundedAmount,
                now);
    }

    private void configureCompleted(
            BookingParty party,
            int refundPercent,
            int penaltyPercent,
            BigDecimal commission) {

        var settlement = settlement(
                party, refundPercent, penaltyPercent, commission);

        settlement.markProcessing(CANCELLED_AT.plusSeconds(1));

        settlement.markCompleted(
                refundPercent == 0 ? null : "refund-001",
                COMPLETED_AT);

        configure(settlement);
    }

    private void configure(BookingCancellationSettlement settlement) {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement));
    }

    private BookingCancellationSettlement settlement(
            BookingParty party,
            int refundPercent,
            int penaltyPercent,
            BigDecimal commission) {

        return new BookingCancellationSettlement(
                BOOKING_ID,
                "cancel-" + BOOKING_ID,
                PAYMENT_ID,
                CUSTOMER_ID,
                PROVIDER_ID,
                "LKR",
                party,
                CANCELLED_AT,
                AMOUNT,
                commission,
                refundPercent,
                percentage(refundPercent),
                penaltyPercent,
                percentage(penaltyPercent),
                CANCELLED_AT);
    }

    private static BigDecimal percentage(int percent) {

        return AMOUNT.multiply(BigDecimal.valueOf(percent))
                .divide(BigDecimal.valueOf(100))
                .setScale(2);
    }

    private static BigDecimal money(String value) {

        return new BigDecimal(value).setScale(2);
    }
}