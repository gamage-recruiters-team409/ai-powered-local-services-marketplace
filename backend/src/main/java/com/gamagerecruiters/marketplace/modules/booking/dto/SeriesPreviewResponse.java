package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;

/**
 * The generated visits with availability (S09). {@code pricePerVisit} is the listing price now; each created
 * booking stores its own price snapshot.
 */
public record SeriesPreviewResponse(
        String providerId,
        String listingId,
        SeriesFrequency frequency,
        int durationMinutes,
        BigDecimal pricePerVisit,
        String currency,
        int maxVisits,
        int maxMonths,
        long availableCount,
        List<Visit> visits
) {
    /** One generated visit; {@code available} false means "Pick another time" or "Skip". */
    public record Visit(int index, Instant slotStart, String localDate, String localStart, String localEnd,
                        boolean available) {
    }
}
