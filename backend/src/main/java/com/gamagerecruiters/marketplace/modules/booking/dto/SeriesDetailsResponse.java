package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;

/**
 * Series details (S10). {@code status} is worked out from the visits: ACTIVE while any visit is open, then
 * COMPLETED (some visit completed), CANCELLED (some cancelled, none completed) or DECLINED (declined / expired).
 */
public record SeriesDetailsResponse(
        String seriesId,
        String ref,
        String status,
        SeriesFrequency frequency,
        String customerId,
        String providerId,
        String listingId,
        String serviceTitle,
        int totalVisits,
        int completed,
        int upcoming,
        int cancelled,
        boolean canCancelFutureVisits,
        List<Visit> visits
) {
    /** One visit; {@code canCancel} is for the viewer (the normal cancel rules of that booking). */
    public record Visit(int index, String bookingId, String ref, Instant slotStart, Instant slotEnd,
                        String localDate, String localStart, BookingStatus status, boolean canCancel) {
    }
}
