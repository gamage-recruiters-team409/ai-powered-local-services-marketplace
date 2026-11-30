package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * Result of a cancellation / withdrawal.
 *
 * @param cancellationsInWindow the user's counted cancellations in the last {@code windowDays} days, including
 *                              this one when it counts ({@code countsTowardsLimit})
 */
public record CancelBookingResponse(
        String bookingId,
        String ref,
        BookingStatus status,
        Instant cancelledAt,
        boolean countsTowardsLimit,
        long cancellationsInWindow,
        int windowDays
) {
}
