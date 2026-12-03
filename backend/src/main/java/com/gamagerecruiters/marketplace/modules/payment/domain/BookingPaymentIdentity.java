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
}
