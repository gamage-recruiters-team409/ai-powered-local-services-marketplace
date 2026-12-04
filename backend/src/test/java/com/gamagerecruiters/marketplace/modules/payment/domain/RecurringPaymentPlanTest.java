package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecurringPaymentPlanTest {

    private static final Instant ACCEPTED =
            Instant.parse("2026-12-01T08:00:00Z");

    private static final Instant DUE =
            ACCEPTED.plusSeconds(86400);

    @Test
    void sumsOriginalVisitFinancialSnapshots() {
        var plan = plan(List.of(
                allocation("booking-1", "customer-1", "5000", "500", DUE),
                allocation("booking-2", "customer-1", "7500", "750", DUE),
                allocation("booking-3", "customer-1", "2500", "250", DUE)));

        assertEquals(3, plan.visitCount());
        assertEquals(new BigDecimal("15000.00"), plan.totalAmount());
        assertEquals(new BigDecimal("1500.00"), plan.totalCommissionAmount());
        assertEquals(new BigDecimal("13500.00"), plan.totalProviderAmount());
    }

    @Test
    void preservesVisitLevelCommissionRounding() {
        var plan = plan(List.of(
                allocation("booking-1", "customer-1", "10.05", "1.01", DUE),
                allocation("booking-2", "customer-1", "10.05", "1.01", DUE)));

        assertEquals(new BigDecimal("20.10"), plan.totalAmount());
        assertEquals(new BigDecimal("2.02"), plan.totalCommissionAmount());
        assertEquals(new BigDecimal("18.08"), plan.totalProviderAmount());
    }

    @Test
    void supportsOneRemainingPayableVisit() {
        var plan = plan(List.of(
                allocation("booking-1", "customer-1", "5000", "500", DUE)));

        assertEquals(1, plan.visitCount());
        assertEquals(new BigDecimal("5000.00"), plan.totalAmount());
    }

    @Test
    void rejectsEmptyAllocations() {
        assertThrows(IllegalArgumentException.class,
                () -> plan(List.of()));
    }

    @Test
    void rejectsDuplicateBookingAllocations() {
        var visit = allocation(
                "booking-1", "customer-1", "5000", "500", DUE);

        assertThrows(IllegalArgumentException.class,
                () -> plan(List.of(visit, visit)));
    }

    @Test
    void rejectsMixedCustomerAllocations() {
        assertThrows(IllegalArgumentException.class,
                () -> plan(List.of(
                        allocation("booking-1", "customer-1", "5000", "500", DUE),
                        allocation("booking-2", "customer-2", "5000", "500", DUE))));
    }

    @Test
    void rejectsDifferentPaymentDeadlines() {
        assertThrows(IllegalArgumentException.class,
                () -> plan(List.of(
                        allocation("booking-1", "customer-1", "5000", "500", DUE),
                        allocation("booking-2", "customer-1", "5000", "500",
                                DUE.plusSeconds(60)))));
    }

    @Test
    void rejectsUnsupportedSeriesCurrency() {
        var visit = allocation(
                "booking-1", "customer-1", "5000", "500", DUE);

        assertThrows(IllegalArgumentException.class,
                () -> new RecurringPaymentPlan(
                        "series-1", "customer-1", "USD", DUE, List.of(visit)));
    }

    @Test
    void rejectsBlankSeriesIdentity() {
        var visit = allocation(
                "booking-1", "customer-1", "5000", "500", DUE);

        assertThrows(IllegalArgumentException.class,
                () -> new RecurringPaymentPlan(
                        "", "customer-1", "LKR", DUE, List.of(visit)));
    }

    @Test
    void defensivelyCopiesOriginalAllocationList() {
        var visits = new ArrayList<RecurringPaymentAllocation>();

        visits.add(allocation(
                "booking-1", "customer-1", "5000", "500", DUE));

        var plan = plan(visits);

        visits.clear();

        assertEquals(1, plan.visitCount());
        assertEquals(new BigDecimal("5000.00"), plan.totalAmount());
    }

    @Test
    void preventsAllocationListMutation() {
        var visit = allocation(
                "booking-1", "customer-1", "5000", "500", DUE);

        var plan = plan(List.of(visit));

        assertThrows(UnsupportedOperationException.class,
                () -> plan.allocations().add(visit));
    }

    private RecurringPaymentPlan plan(
            List<RecurringPaymentAllocation> allocations) {

        return new RecurringPaymentPlan(
                "series-1", "customer-1", "LKR", DUE, allocations);
    }

    private RecurringPaymentAllocation allocation(
            String bookingId,
            String customerId,
            String amount,
            String commission,
            Instant due) {

        return new RecurringPaymentAllocation(
                bookingId, customerId, "provider-1",
                "category-1", new BigDecimal(amount), "LKR",
                new BigDecimal("0.10"), new BigDecimal(commission),
                ACCEPTED.minusSeconds(3600), ACCEPTED, due);
    }
}
