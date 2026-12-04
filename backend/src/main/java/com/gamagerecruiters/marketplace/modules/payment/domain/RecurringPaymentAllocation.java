package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

/**
 * Immutable financial allocation for one visit in a recurring checkout.
 *
 * All values must originate from trusted booking snapshots and the
 * existing payment creation policy.
 *
 * An allocation is not an independent gateway charge.
 */
public record RecurringPaymentAllocation(
        String bookingId,
        String customerId,
        String providerId,
        String categoryId,
        @Field(targetType = FieldType.DECIMAL128)
        BigDecimal amount,
        String currency,
        @Field(targetType = FieldType.DECIMAL128)
        BigDecimal commissionRate,
        @Field(targetType = FieldType.DECIMAL128)
        BigDecimal commissionAmount,
        Instant priceCapturedAt,
        Instant acceptedAt,
        Instant paymentDueAt) {

    public RecurringPaymentAllocation {

        // MongoDB BSON dates retain millisecond precision.
        // Normalize before validating and persisting snapshots.
        if (priceCapturedAt != null) {
            priceCapturedAt = priceCapturedAt.truncatedTo(
                    java.time.temporal.ChronoUnit.MILLIS);
        }
        if (acceptedAt != null) {
            acceptedAt = acceptedAt.truncatedTo(
                    java.time.temporal.ChronoUnit.MILLIS);
        }
        if (paymentDueAt != null) {
            paymentDueAt = paymentDueAt.truncatedTo(
                    java.time.temporal.ChronoUnit.MILLIS);
        }


        requireText(bookingId, "Booking ID");
        requireText(customerId, "Customer ID");
        requireText(providerId, "Provider ID");

        if (categoryId != null) {
            requireText(categoryId, "Category ID");
        }

        if (!"LKR".equals(currency)) {
            throw new IllegalArgumentException(
                    "Unsupported allocation currency");
        }

        amount = normalizeMoney(amount, "Amount");

        if (amount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Allocation amount must be positive");
        }

        Objects.requireNonNull(
                commissionRate, "Commission rate is required");

        if (commissionRate.compareTo(BigDecimal.ZERO) < 0
                || commissionRate.compareTo(BigDecimal.ONE) > 0) {

            throw new IllegalArgumentException(
                    "Commission rate must be between 0 and 1");
        }

        commissionAmount = normalizeMoney(
                commissionAmount, "Commission amount");

        if (commissionAmount.signum() < 0
                || commissionAmount.compareTo(amount) > 0) {

            throw new IllegalArgumentException(
                    "Invalid allocation commission amount");
        }

        BigDecimal expectedCommission = amount
                .multiply(commissionRate)
                .setScale(2, RoundingMode.HALF_UP);

        if (commissionAmount.compareTo(expectedCommission) != 0) {
            throw new IllegalArgumentException(
                    "Commission amount does not match allocation rate");
        }

        Objects.requireNonNull(
                priceCapturedAt, "Price capture timestamp is required");

        Objects.requireNonNull(
                acceptedAt, "Acceptance timestamp is required");

        Objects.requireNonNull(
                paymentDueAt, "Payment deadline is required");

        if (!paymentDueAt.isAfter(acceptedAt)) {
            throw new IllegalArgumentException(
                    "Invalid allocation payment deadline");
        }
    }

    public BigDecimal providerAmount() {
        return amount.subtract(commissionAmount);
    }

    private static BigDecimal normalizeMoney(
            BigDecimal value,
            String fieldName) {

        Objects.requireNonNull(
                value, fieldName + " is required");

        try {
            return value.setScale(
                    2, RoundingMode.UNNECESSARY);

        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    fieldName + " must have at most two decimal places",
                    exception);
        }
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
