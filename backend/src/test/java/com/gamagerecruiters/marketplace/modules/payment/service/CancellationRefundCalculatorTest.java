package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;

class CancellationRefundCalculatorTest {

    private static final Instant SLOT_START =
            Instant.parse("2026-12-03T10:00:00Z");

    private static final BigDecimal AMOUNT =
            new BigDecimal("5000.00");

    private final CancellationRefundCalculator calculator =
            new CancellationRefundCalculator();

    @ParameterizedTest
    @CsvSource({
        "172800, 100, 5000.00",
        "86401, 100, 5000.00",
        "86400, 100, 5000.00",
        "86399, 50, 2500.00",
        "43200, 50, 2500.00",
        "21600, 50, 2500.00",
        "21599, 0, 0.00",
        "3600, 0, 0.00",
        "0, 0, 0.00",
        "-3600, 0, 0.00"
    })
    void calculatesCustomerRefundAtPolicyBoundaries(
            long noticeSeconds,
            int expectedPercent,
            String expectedAmount) {

        var result = calculator.calculate(
                AMOUNT,
                BookingParty.CUSTOMER,
                SLOT_START.minusSeconds(noticeSeconds),
                SLOT_START);

        assertEquals(expectedPercent, result.refundPercent());
        assertEquals(new BigDecimal(expectedAmount), result.refundAmount());
        assertFalse(result.providerPenaltyTrackingRequired());
    }

    @ParameterizedTest
    @ValueSource(longs = {172800, 86400, 21600, 1, 0, -3600})
    void providerCancellationRequiresFullRefundAndPenaltyTracking(
            long noticeSeconds) {

        var result = calculator.calculate(
                AMOUNT,
                BookingParty.PROVIDER,
                SLOT_START.minusSeconds(noticeSeconds),
                SLOT_START);

        assertEquals(100, result.refundPercent());
        assertEquals(AMOUNT, result.refundAmount());
        assertTrue(result.providerPenaltyTrackingRequired());
    }

    @Test
    void roundsPartialRefundToTwoDecimalPlaces() {

        var result = calculator.calculate(
                new BigDecimal("1000.01"),
                BookingParty.CUSTOMER,
                SLOT_START.minusSeconds(43200),
                SLOT_START);

        assertEquals(new BigDecimal("500.01"), result.refundAmount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-100.00", "100.001"})
    void rejectsInvalidCapturedAmounts(String amount) {

        assertThrows(IllegalArgumentException.class, () ->
                calculator.calculate(
                        new BigDecimal(amount),
                        BookingParty.CUSTOMER,
                        SLOT_START.minusSeconds(86400),
                        SLOT_START));
    }

    @Test
    void rejectsMissingCapturedAmount() {
        assertThrows(IllegalArgumentException.class, () ->
                calculator.calculate(
                        null, BookingParty.CUSTOMER,
                        SLOT_START, SLOT_START));
    }

    @Test
    void rejectsMissingCancellationParty() {
        assertThrows(NullPointerException.class, () ->
                calculator.calculate(
                        AMOUNT, null, SLOT_START, SLOT_START));
    }

    @Test
    void rejectsMissingCancellationTime() {
        assertThrows(NullPointerException.class, () ->
                calculator.calculate(
                        AMOUNT, BookingParty.CUSTOMER,
                        null, SLOT_START));
    }

    @Test
    void rejectsMissingBookingStartTime() {
        assertThrows(NullPointerException.class, () ->
                calculator.calculate(
                        AMOUNT, BookingParty.CUSTOMER,
                        SLOT_START, null));
    }
}
