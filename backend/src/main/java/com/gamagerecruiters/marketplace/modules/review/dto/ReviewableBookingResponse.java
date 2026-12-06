package com.gamagerecruiters.marketplace.modules.review.dto;

import java.time.Instant;

/**
 * S09 "To review": a completed booking of the customer that has no review yet and is still inside the 7-day
 * review window. {@code completedAt} is when the completion was confirmed; {@code reviewableUntil} is the end of
 * the window. The booking title and reference come from My Bookings (WP05).
 */
public record ReviewableBookingResponse(
        String bookingId,
        String listingId,
        String providerId,
        String providerName,
        Instant completedAt,
        Instant reviewableUntil
) {
}
