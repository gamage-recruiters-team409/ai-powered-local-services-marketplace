package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Gateway-facing payment attempt for a recurring booking series.
 *
 * The immutable plan preserves the original financial allocation of
 * every included visit.
 *
 * This aggregate is not an additional visit-level financial record.
 * Gateway lifecycle changes must use conditional persistence updates.
 */
@Document(collection = "recurring_series_payments")
public record RecurringSeriesPayment(
        @Id String id,
        RecurringPaymentPlan plan,
        Status status,
        String gatewayRef,
        String gatewayPaymentIntentId,
        String checkoutReservationToken,
        Instant checkoutReservedAt,
        Boolean checkoutSubmissionStarted,
        Instant createdAt,
        Instant updatedAt,
        Instant paidAt,
        String previousPaymentId,
        Instant checkoutExpiryVerifiedAt) {

    public RecurringSeriesPayment(
            String id,
            RecurringPaymentPlan plan,
            Status status,
            String gatewayRef,
            String gatewayPaymentIntentId,
            String checkoutReservationToken,
            Instant checkoutReservedAt,
            Boolean checkoutSubmissionStarted,
            Instant createdAt,
            Instant updatedAt,
            Instant paidAt) {
        this(id, plan, status, gatewayRef, gatewayPaymentIntentId,
                checkoutReservationToken, checkoutReservedAt,
                checkoutSubmissionStarted, createdAt, updatedAt,
                paidAt, null, null);
    }

    public RecurringSeriesPayment {

        Objects.requireNonNull(plan, "Payment plan is required");
        Objects.requireNonNull(status, "Payment status is required");
        Objects.requireNonNull(createdAt, "Creation timestamp is required");
        Objects.requireNonNull(updatedAt, "Update timestamp is required");

        if (!(previousPaymentId == null
                ? initialPaymentId(plan.seriesId())
                : replacementPaymentId(plan.seriesId(), previousPaymentId)).equals(id)) {
            throw new IllegalArgumentException(
                    "Recurring payment identity does not match series");
        }

        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException(
                    "Payment update cannot precede creation");
        }

        if (checkoutExpiryVerifiedAt != null
                && (status != Status.FAILED
                    || gatewayRef == null
                    || gatewayPaymentIntentId != null
                    || paidAt != null
                    || checkoutExpiryVerifiedAt.isBefore(createdAt)
                    || checkoutExpiryVerifiedAt.isAfter(updatedAt))) {
            throw new IllegalArgumentException(
                    "Invalid verified checkout expiry");
        }

        requireOptionalReference(gatewayRef);
        requireOptionalReference(gatewayPaymentIntentId);
        requireOptionalReference(checkoutReservationToken);

        boolean hasReservation =
                checkoutReservationToken != null;

        if (hasReservation != (checkoutReservedAt != null)
                || hasReservation != (checkoutSubmissionStarted != null)) {

            throw new IllegalArgumentException(
                    "Incomplete checkout reservation metadata");
        }

        if (hasReservation
                && (status != Status.INITIATED
                        || gatewayRef != null
                        || gatewayPaymentIntentId != null
                        || paidAt != null)) {

            throw new IllegalArgumentException(
                    "Invalid checkout reservation state");
        }

        if (hasReservation
                && (checkoutReservedAt.isBefore(createdAt)
                        || checkoutReservedAt.isAfter(updatedAt))) {

            throw new IllegalArgumentException(
                    "Invalid checkout reservation timestamp");
        }

        if (status == Status.CAPTURED) {

            if (gatewayRef == null
                    || gatewayPaymentIntentId == null
                    || paidAt == null) {

                throw new IllegalArgumentException(
                        "Verified capture metadata is required");
            }

            if (paidAt.isBefore(createdAt)
                    || paidAt.isAfter(updatedAt)) {

                throw new IllegalArgumentException(
                        "Invalid capture timestamp");
            }

        } else if (gatewayPaymentIntentId != null || paidAt != null) {

            throw new IllegalArgumentException(
                    "Uncaptured payment cannot contain capture metadata");
        }
    }

    /**
     * Creates the initial internal attempt without contacting a gateway.
     */
    public static RecurringSeriesPayment initiate(
            RecurringPaymentPlan plan,
            Instant now) {

        Objects.requireNonNull(plan, "Payment plan is required");
        Objects.requireNonNull(now, "Creation timestamp is required");

        for (RecurringPaymentAllocation allocation : plan.allocations()) {

            if (now.isBefore(allocation.acceptedAt())
                    || now.isAfter(allocation.paymentDueAt())) {

                throw new IllegalArgumentException(
                        "Recurring payment is outside the initiation window");
            }
        }

        return new RecurringSeriesPayment(
                initialPaymentId(plan.seriesId()),
                plan,
                Status.INITIATED,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                null);
    }

    /**
     * Stable internal identity for the original series payment attempt.
     */
    public static String initialPaymentId(String seriesId) {

        if (seriesId == null
                || seriesId.isBlank()
                || !seriesId.equals(seriesId.trim())) {

            throw new IllegalArgumentException(
                    "Series ID is invalid");
        }

        return "wp07-series-" + UUID.nameUUIDFromBytes(
                ("wp07:initial-series-payment:" + seriesId)
                        .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Stable identity for the next attempt following a verified
     * expired and unpaid recurring checkout.
     */
    public static String replacementPaymentId(
            String seriesId,
            String previousPaymentId) {

        String initialId = initialPaymentId(seriesId);

        if (previousPaymentId == null
                || !previousPaymentId.matches(
                        "wp07-series-[0-9a-f-]{36}")) {
            throw new IllegalArgumentException(
                    "Previous recurring payment identity is invalid");
        }

        return "wp07-series-" + UUID.nameUUIDFromBytes(
                ("wp07:replacement-series-payment:"
                        + initialId + ":" + previousPaymentId)
                        .getBytes(StandardCharsets.UTF_8));
    }

    public BigDecimal totalAmount() {
        return plan.totalAmount();
    }

    public String currency() {
        return plan.currency();
    }

    private static void requireOptionalReference(String reference) {

        if (reference != null
                && (reference.isBlank()
                        || !reference.equals(reference.trim()))) {

            throw new IllegalArgumentException(
                    "Payment reference is invalid");
        }
    }

    /**
     * Gateway capture state, not the individual visit settlement state.
     */
    public enum Status {
        INITIATED,
        CAPTURED,
        FAILED
    }
}
