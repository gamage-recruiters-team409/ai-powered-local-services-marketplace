package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable financial plan for a single recurring series checkout.
 *
 * The original visit allocations must be preserved throughout checkout,
 * capture, reconciliation and subsequent refund processing.
 *
 * This plan does not represent an additional financial transaction.
 */
public record RecurringPaymentPlan(
        String seriesId,
        String customerId,
        String currency,
        Instant paymentDueAt,
        List<RecurringPaymentAllocation> allocations) {

    public RecurringPaymentPlan {

        // MongoDB BSON dates retain millisecond precision.
        // Normalize before validating and persisting snapshots.
        if (paymentDueAt != null) {
            paymentDueAt = paymentDueAt.truncatedTo(
                    java.time.temporal.ChronoUnit.MILLIS);
        }


        requireText(seriesId, "Series ID");
        requireText(customerId, "Customer ID");

        if (!"LKR".equals(currency)) {
            throw new IllegalArgumentException(
                    "Unsupported recurring payment currency");
        }

        Objects.requireNonNull(
                paymentDueAt, "Payment deadline is required");

        allocations = List.copyOf(
                Objects.requireNonNull(
                        allocations, "Visit allocations are required"));

        if (allocations.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one payable visit is required");
        }

        Set<String> bookingIds = new HashSet<>();

        for (RecurringPaymentAllocation allocation : allocations) {

            if (!bookingIds.add(allocation.bookingId())) {
                throw new IllegalArgumentException(
                        "Duplicate booking allocation");
            }

            if (!customerId.equals(allocation.customerId())) {
                throw new IllegalArgumentException(
                        "Allocation customer does not match series customer");
            }

            if (!currency.equals(allocation.currency())) {
                throw new IllegalArgumentException(
                        "Allocation currency does not match series currency");
            }

            if (!paymentDueAt.equals(allocation.paymentDueAt())) {
                throw new IllegalArgumentException(
                        "Recurring visits must share one payment deadline");
            }
        }
    }

    /**
     * Total amount submitted to the hosted checkout gateway.
     */
    public BigDecimal totalAmount() {
        return allocations.stream()
                .map(RecurringPaymentAllocation::amount)
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
    }

    /**
     * Sum of the original visit-level commission snapshots.
     */
    public BigDecimal totalCommissionAmount() {
        return allocations.stream()
                .map(RecurringPaymentAllocation::commissionAmount)
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
    }

    /**
     * Original provider allocation before refunds or penalties.
     */
    public BigDecimal totalProviderAmount() {
        return totalAmount().subtract(totalCommissionAmount());
    }

    public int visitCount() {
        return allocations.size();
    }

    private static void requireText(
            String value,
            String fieldName) {

        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())) {

            throw new IllegalArgumentException(
                    fieldName + " is invalid");
        }
    }
}
