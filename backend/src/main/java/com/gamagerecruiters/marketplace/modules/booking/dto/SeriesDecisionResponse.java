package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/** Provider decision on a whole series: the visits it changed and their new status. */
public record SeriesDecisionResponse(
        String seriesId,
        String ref,
        BookingStatus status,
        List<String> bookingIds,
        Instant acceptedAt,
        Instant paymentDueAt
) {
}
