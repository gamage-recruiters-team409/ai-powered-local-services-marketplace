package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;

/** A created recurring booking and its visits (each a normal booking with this {@code seriesId}). */
public record SeriesResponse(
        String seriesId,
        String ref,
        SeriesFrequency frequency,
        Instant firstSlotStart,
        Instant responseDeadline,
        List<BookingResponse> visits
) {
}
