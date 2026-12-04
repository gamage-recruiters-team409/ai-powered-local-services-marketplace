package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class RecurringPaymentAllocationTest {

    private static final Instant ACCEPTED =
            Instant.parse("2026-12-01T08:00:00Z");

    private static final Instant DUE =
            ACCEPTED.plusSeconds(86400);

    @Test
    void calculatesProviderAmount() {
        var allocation = allocation("5000", "500", "LKR");

        assertEquals(new BigDecimal("5000.00"), allocation.amount());
        assertEquals(new BigDecimal("500.00"), allocation.commissionAmount());
        assertEquals(new BigDecimal("4500.00"), allocation.providerAmount());
    }

    @Test
    void supportsZeroCommission() {
        assertEquals(new BigDecimal("5000.00"),
                allocationWithRate("5000", "0", "0").providerAmount());
    }

    @Test
    void supportsFullCommission() {
        assertEquals(new BigDecimal("0.00"),
                allocationWithRate("5000", "5000", "1").providerAmount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "100.001"})
    void rejectsInvalidAmount(String amount) {
        assertThrows(IllegalArgumentException.class,
                () -> allocation(amount, "0", "LKR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "5000.01", "10.001"})
    void rejectsInvalidCommission(String commission) {
        assertThrows(IllegalArgumentException.class,
                () -> allocation("5000", commission, "LKR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"USD", "lkr", ""})
    void rejectsUnsupportedCurrency(String currency) {
        assertThrows(IllegalArgumentException.class,
                () -> allocation("5000", "500", currency));
    }

    @Test
    void rejectsNegativeCommissionRate() {
        assertThrows(IllegalArgumentException.class,
                () -> new RecurringPaymentAllocation(
                        "booking-1", "customer-1", "provider-1",
                        "category-1", new BigDecimal("5000"), "LKR",
                        new BigDecimal("-1"), new BigDecimal("500"),
                        ACCEPTED.minusSeconds(3600), ACCEPTED, DUE));
    }

    @Test
    void rejectsInvalidDeadline() {
        assertThrows(IllegalArgumentException.class,
                () -> new RecurringPaymentAllocation(
                        "booking-1", "customer-1", "provider-1",
                        "category-1", new BigDecimal("5000"), "LKR",
                        new BigDecimal("0.10"), new BigDecimal("500"),
                        ACCEPTED.minusSeconds(3600), ACCEPTED, ACCEPTED));
    }

    @Test
    void supportsLegacyMissingCategory() {
        var allocation = new RecurringPaymentAllocation(
                "booking-1", "customer-1", "provider-1",
                null, new BigDecimal("5000"), "LKR",
                new BigDecimal("0.10"), new BigDecimal("500"),
                ACCEPTED.minusSeconds(3600), ACCEPTED, DUE);

        assertNull(allocation.categoryId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " booking-1"})
    void rejectsInvalidBookingIdentity(String bookingId) {
        assertThrows(IllegalArgumentException.class,
                () -> new RecurringPaymentAllocation(
                        bookingId, "customer-1", "provider-1",
                        "category-1", new BigDecimal("5000"), "LKR",
                        new BigDecimal("0.10"), new BigDecimal("500"),
                        ACCEPTED.minusSeconds(3600), ACCEPTED, DUE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.01", "10", "100"})
    void rejectsRateAboveOne(String rate) {
        assertThrows(IllegalArgumentException.class,
                () -> allocationWithRate("5000", "500", rate));
    }

    @Test
    void rejectsCommissionBelowExpectedAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> allocation("5000", "499.99", "LKR"));
    }

    @Test
    void rejectsCommissionAboveExpectedAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> allocation("5000", "500.01", "LKR"));
    }

    @Test
    void preservesHalfUpCommissionRounding() {
        var allocation = allocation("10.05", "1.01", "LKR");

        assertEquals(new BigDecimal("1.01"),
                allocation.commissionAmount());

        assertEquals(new BigDecimal("9.04"),
                allocation.providerAmount());
    }

    private RecurringPaymentAllocation allocationWithRate(
            String amount, String commission, String rate) {

        return new RecurringPaymentAllocation(
                "booking-1", "customer-1", "provider-1",
                "category-1", new BigDecimal(amount), "LKR",
                new BigDecimal(rate), new BigDecimal(commission),
                ACCEPTED.minusSeconds(3600), ACCEPTED, DUE);
    }

    private RecurringPaymentAllocation allocation(
            String amount, String commission, String currency) {

        return new RecurringPaymentAllocation(
                "booking-1", "customer-1", "provider-1",
                "category-1", new BigDecimal(amount), currency,
                new BigDecimal("0.10"), new BigDecimal(commission),
                ACCEPTED.minusSeconds(3600), ACCEPTED, DUE);
    }
}
