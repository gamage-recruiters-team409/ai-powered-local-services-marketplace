package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;

class CancellationRefundPolicyTest {

    private static final Instant CANCELLED_AT = Instant.parse("2026-11-30T10:00:00Z");

    private static final BigDecimal AMOUNT = new BigDecimal("10000.00");

    private final CancellationRefundCalculator calculator = new CancellationRefundCalculator();

    @Test
    void appliesCustomPartialRefundPercentage() {
        var result = calculateCustomerRefund(12, 48, 8, 35);

        assertEquals(35, result.refundPercent());
        assertEquals(new BigDecimal("3500.00"), result.refundAmount());
        assertFalse(result.providerPenaltyTrackingRequired());
    }

    @Test
    void appliesFullRefundAtExactBoundary() {
        var result = calculateCustomerRefund(48, 48, 8, 35);

        assertEquals(100, result.refundPercent());
        assertEquals(AMOUNT, result.refundAmount());
    }

    @Test
    void appliesPartialRefundAtExactBoundary() {
        var result = calculateCustomerRefund(8, 48, 8, 35);

        assertEquals(35, result.refundPercent());
        assertEquals(new BigDecimal("3500.00"), result.refundAmount());
    }

    @Test
    void appliesPartialRefundImmediatelyBelowFullRefundBoundary() {
        var result = calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                CANCELLED_AT.plus(48, ChronoUnit.HOURS).minusSeconds(1),
                48, 8, 35);

        assertEquals(35, result.refundPercent());
    }

    @Test
    void appliesZeroRefundImmediatelyBelowPartialRefundBoundary() {
        var result = calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                CANCELLED_AT.plus(8, ChronoUnit.HOURS).minusSeconds(1),
                48, 8, 35);

        assertEquals(0, result.refundPercent());
        assertEquals(new BigDecimal("0.00"), result.refundAmount());
    }

    @Test
    void preservesFullRefundForProviderCancellation() {
        var result = calculator.calculate(
                AMOUNT,
                BookingParty.PROVIDER,
                CANCELLED_AT,
                CANCELLED_AT.plus(1, ChronoUnit.HOURS),
                48, 8, 35);

        assertEquals(100, result.refundPercent());
        assertEquals(AMOUNT, result.refundAmount());
        assertTrue(result.providerPenaltyTrackingRequired());
    }

    @Test
    void rejectsNegativeRefundWindow() {
        assertThrows(IllegalArgumentException.class,
                () -> calculateCustomerRefund(12, 48, -1, 35));
    }

    @Test
    void rejectsReversedRefundWindows() {
        assertThrows(IllegalArgumentException.class,
                () -> calculateCustomerRefund(12, 8, 48, 35));
    }

    @Test
    void rejectsNegativeRefundPercentage() {
        assertThrows(IllegalArgumentException.class,
                () -> calculateCustomerRefund(12, 48, 8, -1));
    }

    @Test
    void rejectsRefundPercentageAboveOneHundred() {
        assertThrows(IllegalArgumentException.class,
                () -> calculateCustomerRefund(12, 48, 8, 101));
    }

    @Test
    void roundsRefundAmountToTwoDecimalPlaces() {
        var result = calculator.calculate(
                new BigDecimal("100.01"),
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                CANCELLED_AT.plus(12, ChronoUnit.HOURS),
                48, 8, 50);

        assertEquals(new BigDecimal("50.01"), result.refundAmount());
    }

    @Test
    void preservesExistingDefaultPolicy() {
        Instant slotStart = CANCELLED_AT.plus(12, ChronoUnit.HOURS);

        var existing = calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                slotStart);

        var configurable = calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                slotStart,
                24, 6, 50);

        assertEquals(existing, configurable);
        assertEquals(50, configurable.refundPercent());
    }

    @Test
    void acceptsCustomCustomerSettlementPercentage() {
        var settlement = createSettlement(
                BookingParty.CUSTOMER,
                35, "3500.00",
                0, "0.00");

        assertEquals(35, settlement.getRefundPercent());
        assertEquals(
                new BigDecimal("3500.00"),
                settlement.getRefundAmount());

        assertDoesNotThrow(settlement::validateFinancialSnapshot);
    }

    @Test
    void rejectsCustomSettlementWithIncorrectRefundAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> createSettlement(
                        BookingParty.CUSTOMER,
                        35, "3000.00",
                        0, "0.00"));
    }

    @Test
    void rejectsSettlementPercentageOutsideValidRange() {
        assertThrows(IllegalArgumentException.class,
                () -> createSettlement(
                        BookingParty.CUSTOMER,
                        101, "10000.00",
                        0, "0.00"));

        assertThrows(IllegalArgumentException.class,
                () -> createSettlement(
                        BookingParty.CUSTOMER,
                        -1, "0.00",
                        0, "0.00"));
    }

    @Test
    void preservesCustomerCancellationPenaltyProtection() {
        assertThrows(IllegalArgumentException.class,
                () -> createSettlement(
                        BookingParty.CUSTOMER,
                        35, "3500.00",
                        10, "1000.00"));
    }

    @Test
    void preservesProviderFullRefundRequirement() {
        assertThrows(IllegalArgumentException.class,
                () -> createSettlement(
                        BookingParty.PROVIDER,
                        35, "3500.00",
                        30, "3000.00"));
    }

    private CancellationRefundCalculator.CancellationRefundDecision calculateCustomerRefund(
            long noticeHours,
            long fullRefundHours,
            long partialRefundHours,
            int partialRefundPercent) {

        return calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                CANCELLED_AT,
                CANCELLED_AT.plus(noticeHours, ChronoUnit.HOURS),
                fullRefundHours,
                partialRefundHours,
                partialRefundPercent);
    }

    private BookingCancellationSettlement createSettlement(
            BookingParty party,
            int refundPercent,
            String refundAmount,
            int penaltyPercent,
            String penaltyAmount) {

        return new BookingCancellationSettlement(
                "booking-001",
                "cancel-booking-001",
                "payment-001",
                "customer-001",
                "provider-001",
                "LKR",
                party,
                CANCELLED_AT,
                AMOUNT,
                new BigDecimal("1000.00"),
                refundPercent,
                new BigDecimal(refundAmount),
                penaltyPercent,
                new BigDecimal(penaltyAmount),
                CANCELLED_AT.plusSeconds(1));
    }
}