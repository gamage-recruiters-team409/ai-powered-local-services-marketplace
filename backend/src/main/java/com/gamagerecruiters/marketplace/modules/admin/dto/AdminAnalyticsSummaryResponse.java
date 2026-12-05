package com.gamagerecruiters.marketplace.modules.admin.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record AdminAnalyticsSummaryResponse(
        MetricItem users,
        MetricItem providers,
        MetricItem bookings,
        MetricItem bookingValue,
        MetricItem commission,
        MetricItem refunds,
        MetricItem openDisputes,
        MetricItem pendingVerifications,
        MetricItem adminAccounts,
        DisputeBreakdown disputeBreakdown,
        List<AuditActivityItem> recentAuditActivity,
        ChartSection<List<DailyBookingPoint>> bookingsOverTime,
        ChartSection<Map<String, Long>> bookingsByStatus,
        ChartSection<List<ValueCommissionPoint>> bookingValueVsCommission
) {
    public AdminAnalyticsSummaryResponse(
            MetricItem users,
            MetricItem providers,
            MetricItem bookings,
            MetricItem bookingValue,
            MetricItem commission,
            MetricItem refunds,
            MetricItem openDisputes,
            MetricItem pendingVerifications,
            MetricItem adminAccounts,
            DisputeBreakdown disputeBreakdown,
            List<AuditActivityItem> recentAuditActivity) {
        this(users, providers, bookings, bookingValue, commission, refunds, openDisputes,
                pendingVerifications, adminAccounts, disputeBreakdown, recentAuditActivity,
                ChartSection.unavailable("WP05 Booking System"),
                ChartSection.unavailable("WP05 Booking System"),
                ChartSection.unavailable("WP07 Payment Gateway"));
    }

    public record ChartSection<T>(
            boolean available,
            String source,
            T data
    ) {
        public static <T> ChartSection<T> unavailable(String source) {
            return new ChartSection<>(false, source, null);
        }

        public static <T> ChartSection<T> available(T data, String source) {
            return new ChartSection<>(true, source, data);
        }
    }

    public record DailyBookingPoint(String date, long count) {}

    public record ValueCommissionPoint(String date, BigDecimal bookingValue, BigDecimal commission) {}
    public record MetricItem(
            Object value,
            boolean available,
            String source,
            Double deltaPct
    ) {
        public static MetricItem unavailable(String source) {
            return new MetricItem(null, false, source, null);
        }

        public static MetricItem available(Object value, String source) {
            return new MetricItem(value, true, source, null);
        }
    }

    public record DisputeBreakdown(
            long underReview,
            long awaitingResponse,
            long appealed,
            long manualReview
    ) {}

    public record AuditActivityItem(
            String id,
            String actorId,
            String action,
            String reason,
            String targetUserId,
            String outcome,
            Instant createdAt
    ) {}
}
