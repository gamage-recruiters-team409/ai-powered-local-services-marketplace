package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

/** Result of cancelling all future visits; counted as ONE cancellation for the 30-day count. */
public record CancelSeriesResponse(
        String seriesId,
        String ref,
        List<String> cancelledBookingIds,
        Instant cancelledAt,
        long cancellationsInWindow,
        int windowDays
) {
}
