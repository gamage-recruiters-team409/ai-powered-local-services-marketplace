package com.gamagerecruiters.marketplace.modules.booking.dto.stats;

public record PublicProviderMetrics(
        Long completedBookings,
        Double completionRate,
        String responseTimeText
) {
    public static final PublicProviderMetrics EMPTY = new PublicProviderMetrics(null, null, null);
}
