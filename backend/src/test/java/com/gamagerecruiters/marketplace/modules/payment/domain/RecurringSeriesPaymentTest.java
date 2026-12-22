package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class RecurringSeriesPaymentTest {

    private static final Instant ACCEPTED =
            Instant.parse("2026-12-01T08:00:00Z");

    private static final Instant DUE =
            ACCEPTED.plusSeconds(86400);

    private static final Instant CREATED =
            ACCEPTED.plusSeconds(3600);

    private static final Instant UPDATED =
            CREATED.plusSeconds(60);

    private static final String SERIES = "series-1";

    @Test
    void createsInitialSeriesPayment() {
        var payment = RecurringSeriesPayment.initiate(
                plan(), CREATED);

        assertEquals(
                RecurringSeriesPayment.initialPaymentId(SERIES),
                payment.id());

        assertEquals(
                RecurringSeriesPayment.Status.INITIATED,
                payment.status());

        assertEquals(new BigDecimal("15000.00"),
                payment.totalAmount());

        assertEquals("LKR", payment.currency());
        assertEquals(3, payment.plan().visitCount());
        assertEquals(CREATED, payment.createdAt());
        assertEquals(CREATED, payment.updatedAt());

        assertNull(payment.gatewayRef());
        assertNull(payment.gatewayPaymentIntentId());
        assertNull(payment.checkoutReservationToken());
        assertNull(payment.checkoutReservedAt());
        assertNull(payment.checkoutSubmissionStarted());
        assertNull(payment.paidAt());
    }

    @Test
    void producesDeterministicSeriesIdentity() {
        assertEquals(
                RecurringSeriesPayment.initialPaymentId(SERIES),
                RecurringSeriesPayment.initialPaymentId(SERIES));

        assertTrue(
                RecurringSeriesPayment.initialPaymentId(SERIES)
                        .startsWith("wp07-series-"));
    }

    @Test
    void separatesDifferentSeriesIdentities() {
        assertNotEquals(
                RecurringSeriesPayment.initialPaymentId("series-1"),
                RecurringSeriesPayment.initialPaymentId("series-2"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " series-1", "series-1 "})
    void rejectsInvalidSeriesIdentity(String seriesId) {
        assertThrows(IllegalArgumentException.class,
                () -> RecurringSeriesPayment.initialPaymentId(seriesId));
    }

    @Test
    void rejectsMismatchedPersistedIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> new RecurringSeriesPayment(
                        "wrong-id", plan(),
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, null, null, null,
                        CREATED, UPDATED, null));
    }

    @Test
    void rejectsCreationBeforeAcceptance() {
        assertThrows(IllegalArgumentException.class,
                () -> RecurringSeriesPayment.initiate(
                        plan(), ACCEPTED.minusNanos(1)));
    }

    @Test
    void rejectsCreationAfterDeadline() {
        assertThrows(IllegalArgumentException.class,
                () -> RecurringSeriesPayment.initiate(
                        plan(), DUE.plusNanos(1)));
    }

    @Test
    void allowsExactAcceptanceBoundary() {
        assertEquals(ACCEPTED,
                RecurringSeriesPayment.initiate(
                        plan(), ACCEPTED).createdAt());
    }

    @Test
    void allowsExactDeadlineBoundary() {
        assertEquals(DUE,
                RecurringSeriesPayment.initiate(
                        plan(), DUE).createdAt());
    }

    @Test
    void rejectsMissingPlan() {
        assertThrows(NullPointerException.class,
                () -> RecurringSeriesPayment.initiate(
                        null, CREATED));
    }

    @Test
    void rejectsMissingCreationTime() {
        assertThrows(NullPointerException.class,
                () -> RecurringSeriesPayment.initiate(
                        plan(), null));
    }

    @Test
    void rejectsUpdateBeforeCreation() {
        assertThrows(IllegalArgumentException.class,
                () -> new RecurringSeriesPayment(
                        RecurringSeriesPayment.initialPaymentId(SERIES),
                        plan(),
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, null, null, null,
                        CREATED, CREATED.minusSeconds(1), null));
    }

    @Test
    void acceptsReservationBeforeSubmission() {
        var payment = state(
                RecurringSeriesPayment.Status.INITIATED,
                null, null, "reservation-1",
                CREATED, false, null);

        assertEquals("reservation-1",
                payment.checkoutReservationToken());

        assertEquals(Boolean.FALSE,
                payment.checkoutSubmissionStarted());
    }

    @Test
    void acceptsReservationAfterSubmissionAuthorization() {
        var payment = state(
                RecurringSeriesPayment.Status.INITIATED,
                null, null, "reservation-1",
                CREATED, true, null);

        assertEquals(Boolean.TRUE,
                payment.checkoutSubmissionStarted());
    }

    @Test
    void rejectsReservationWithoutTimestamp() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, "reservation-1",
                        null, false, null));
    }

    @Test
    void rejectsReservationWithoutSubmissionMarker() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, "reservation-1",
                        CREATED, null, null));
    }

    @Test
    void rejectsReservationMetadataWithoutToken() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, null,
                        CREATED, false, null));
    }

    @Test
    void rejectsReservationBeforeCreation() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, "reservation-1",
                        CREATED.minusSeconds(1), false, null));
    }

    @Test
    void rejectsReservationAfterUpdate() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        null, null, "reservation-1",
                        UPDATED.plusSeconds(1), true, null));
    }

    @Test
    void rejectsAttachedSessionWithActiveReservation() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        "cs_test_series", null, "reservation-1",
                        CREATED, true, null));
    }

    @Test
    void acceptsAttachedUncapturedSession() {
        var payment = state(
                RecurringSeriesPayment.Status.INITIATED,
                "cs_test_series", null, null,
                null, null, null);

        assertEquals("cs_test_series", payment.gatewayRef());
        assertNull(payment.paidAt());
        assertNull(payment.gatewayPaymentIntentId());
    }

    @Test
    void acceptsVerifiedCaptureMetadata() {
        var payment = state(
                RecurringSeriesPayment.Status.CAPTURED,
                "cs_test_series", "pi_test_series", null,
                null, null, UPDATED);

        assertEquals(
                RecurringSeriesPayment.Status.CAPTURED,
                payment.status());

        assertEquals("pi_test_series",
                payment.gatewayPaymentIntentId());

        assertEquals(UPDATED, payment.paidAt());

        assertEquals(new BigDecimal("15000.00"),
                payment.totalAmount());
    }

    @Test
    void rejectsCaptureWithoutSession() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.CAPTURED,
                        null, "pi_test_series", null,
                        null, null, UPDATED));
    }

    @Test
    void rejectsCaptureWithoutPaymentIntent() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.CAPTURED,
                        "cs_test_series", null, null,
                        null, null, UPDATED));
    }

    @Test
    void rejectsCaptureWithoutPaidTimestamp() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.CAPTURED,
                        "cs_test_series", "pi_test_series", null,
                        null, null, null));
    }

    @Test
    void rejectsCaptureBeforeCreation() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.CAPTURED,
                        "cs_test_series", "pi_test_series", null,
                        null, null, CREATED.minusSeconds(1)));
    }

    @Test
    void rejectsCaptureAfterUpdate() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.CAPTURED,
                        "cs_test_series", "pi_test_series", null,
                        null, null, UPDATED.plusSeconds(1)));
    }

    @Test
    void rejectsUncapturedPaymentWithPaymentIntent() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        "cs_test_series", "pi_test_series", null,
                        null, null, null));
    }

    @Test
    void rejectsUncapturedPaymentWithPaidTimestamp() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        "cs_test_series", null, null,
                        null, null, UPDATED));
    }

    @Test
    void rejectsFailedPaymentWithActiveReservation() {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.FAILED,
                        null, null, "reservation-1",
                        CREATED, true, null));
    }

    @Test
    void acceptsFailedPaymentWithoutCaptureMetadata() {
        var payment = state(
                RecurringSeriesPayment.Status.FAILED,
                "cs_test_series", null, null,
                null, null, null);

        assertEquals(
                RecurringSeriesPayment.Status.FAILED,
                payment.status());

        assertNull(payment.paidAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " cs_test_series", "cs_test_series "})
    void rejectsMalformedGatewayReference(String reference) {
        assertThrows(IllegalArgumentException.class,
                () -> state(
                        RecurringSeriesPayment.Status.INITIATED,
                        reference, null, null,
                        null, null, null));
    }

    private RecurringSeriesPayment state(
            RecurringSeriesPayment.Status status,
            String gatewayRef,
            String paymentIntent,
            String reservationToken,
            Instant reservedAt,
            Boolean submissionStarted,
            Instant paidAt) {

        return new RecurringSeriesPayment(
                RecurringSeriesPayment.initialPaymentId(SERIES),
                plan(),
                status,
                gatewayRef,
                paymentIntent,
                reservationToken,
                reservedAt,
                submissionStarted,
                CREATED,
                UPDATED,
                paidAt);
    }

    private RecurringPaymentPlan plan() {
        return new RecurringPaymentPlan(
                SERIES,
                "customer-1",
                "LKR",
                DUE,
                List.of(
                        allocation("booking-1"),
                        allocation("booking-2"),
                        allocation("booking-3")));
    }

    private RecurringPaymentAllocation allocation(String bookingId) {
        return new RecurringPaymentAllocation(
                bookingId,
                "customer-1",
                "provider-1",
                "category-1",
                new BigDecimal("5000.00"),
                "LKR",
                new BigDecimal("0.10"),
                new BigDecimal("500.00"),
                ACCEPTED.minusSeconds(3600),
                ACCEPTED,
                DUE);
    }
}
