package com.gamagerecruiters.marketplace.modules.admin.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Aggregated provider performance analytics response for the ADMIN console (WP09).
 * Real dispute counts per provider; external aggregates return available: false.
 */
public record AdminProviderAnalyticsResponse(
        MetricItem activeProviders,
        MetricItem averageRating,
        MetricItem completionRate,
        MetricItem cancellationRate,
        TopProvidersSection topProvidersByBookings,
        CompletionRateHistorySection completionRateHistory,
        ProviderDirectorySection providerDirectory
) {

    public record MetricItem(
            Object value,
            boolean available,
            String source,
            String reason,
            Double deltaPct,
            Map<String, Object> metadata
    ) {
        public static MetricItem unavailable(String source, String reason) {
            return new MetricItem(null, false, source, reason, null, Map.of());
        }

        public static MetricItem available(Object value, String source, Map<String, Object> metadata) {
            return new MetricItem(value, true, source, null, null, metadata);
        }
    }

    public record TopProvidersSection(
            boolean available,
            String source,
            String reason,
            List<TopProviderItem> items
    ) {}

    public record TopProviderItem(
            String providerId,
            String name,
            String category,
            long bookings
    ) {}

    public record CompletionRateHistorySection(
            boolean available,
            String source,
            String reason,
            Double benchmarkPct,
            List<HistoryPoint> points
    ) {}

    public record HistoryPoint(
            String month,
            Double actualPct,
            Double benchmarkPct
    ) {}

    public record ProviderDirectorySection(
            List<ProviderRow> rows,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}

    public record ProviderRow(
            String providerId,
            String name,
            String category,
            Instant joinedDate,
            boolean verified,
            MetricColumn bookings,
            RatingColumn rating,
            MetricColumn cancellationRate,
            DisputesColumn disputes
    ) {}

    public record MetricColumn(
            Object value,
            boolean available,
            String source
    ) {
        public static MetricColumn unavailable(String source) {
            return new MetricColumn(null, false, source);
        }

        public static MetricColumn available(Object value, String source) {
            return new MetricColumn(value, true, source);
        }
    }

    public record RatingColumn(
            Double average,
            int reviewCount,
            boolean available,
            String source
    ) {}

    public record DisputesColumn(
            long total,
            long underReview,
            long resolved,
            boolean available,
            String source
    ) {}
}
