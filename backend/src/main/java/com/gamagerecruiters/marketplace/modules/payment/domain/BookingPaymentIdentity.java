package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Shared deterministic identity for the initial payment of a booking.
 *
 * Individual and recurring checkout workflows must use the same
 * identity to prevent conflicting initial payment records.
 *
 * Existing payment identifiers must remain backward compatible.
 */
public final class BookingPaymentIdentity {

    private BookingPaymentIdentity() {
    }

    public static String initialPaymentId(String bookingId) {

        if (bookingId == null
                || bookingId.isBlank()
                || !bookingId.equals(bookingId.trim())) {

            throw new IllegalArgumentException(
                    "Booking ID is invalid");
        }

        return "wp07-initial-" + UUID.nameUUIDFromBytes(
                ("wp07:initial-payment:" + bookingId)
                        .getBytes(StandardCharsets.UTF_8));
    }

    public static String recurringReplacementPaymentId(
            String bookingId,
            String seriesPaymentId) {

        String initialId = initialPaymentId(bookingId);

        if (seriesPaymentId == null
                || !seriesPaymentId.matches(
                        "wp07-series-[0-9a-f]{8}-[0-9a-f]{4}-"
                        + "[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {

            throw new IllegalArgumentException(
                    "Invalid recurring replacement payment ID");
        }

        return "wp07-recurring-" + UUID.nameUUIDFromBytes(
                ("wp07:replacement-visit-payment:"
                        + initialId + ":" + seriesPaymentId)
                        .getBytes(StandardCharsets.UTF_8));
    }


    public static String recurringVisitPaymentId(
            String bookingId,
            String seriesId,
            String seriesPaymentId) {

        if (RecurringSeriesPayment.initialPaymentId(seriesId)
                .equals(seriesPaymentId)) {
            return initialPaymentId(bookingId);
        }

        return recurringReplacementPaymentId(
                bookingId, seriesPaymentId);
    }
}
