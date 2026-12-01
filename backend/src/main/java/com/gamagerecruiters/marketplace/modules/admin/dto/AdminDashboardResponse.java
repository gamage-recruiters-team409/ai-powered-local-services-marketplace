package com.gamagerecruiters.marketplace.modules.admin.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Aggregated operational dashboard response for the ADMIN console (WP09).
 */
public record AdminDashboardResponse(
        MetricItem openDisputes,
        MetricItem appealsWaiting,
        MetricItem reportedContent,
        MetricItem overdueBookings,
        VelocityData disputesRaisedVsResolved,
        DisputesByReason disputesByReason,
        List<RecentDisputeItem> recentDisputes,
        NeedsAttentionQueue needsAttention
) {

    public record MetricItem(
            Object value,
            boolean available,
            String source,
            String reason,
            Double deltaPct,
            Map<String, Object> metadata
    ) {
        public static MetricItem available(Object value, String source, Map<String, Object> metadata) {
            return new MetricItem(value, true, source, null, null, metadata);
        }

        public static MetricItem available(Object value, String source, Double deltaPct, Map<String, Object> metadata) {
            return new MetricItem(value, true, source, null, deltaPct, metadata);
        }

        public static MetricItem unavailable(String source, String reason) {
            return new MetricItem(null, false, source, reason, null, Map.of());
        }
    }

    public record VelocityData(
            boolean available,
            String source,
            Double resolutionVelocityPct,
            Double avgResolutionHours,
            List<VelocityPoint> series
    ) {}

    public record VelocityPoint(
            String date,
            long raised,
            long resolved
    ) {}

    public record DisputesByReason(
            boolean available,
            String source,
            long totalCases,
            String highestFrictionCategory,
            List<ReasonBreakdown> distribution
    ) {}

    public record ReasonBreakdown(
            String reason,
            String label,
            long count,
            double percentage
    ) {}

    public record RecentDisputeItem(
            String disputeId,
            String caseId,
            String customerName,
            String providerName,
            String reason,
            String status,
            Instant raisedAt,
            boolean highPriority
    ) {}

    public record NeedsAttentionQueue(
            QueueItem appealsWaiting,
            QueueItem overdueBookings,
            QueueItem lateCases,
            QueueItem repeatCancellations,
            DispatchStatus automatedDispatch
    ) {}

    public record QueueItem(
            long count,
            boolean available,
            String note,
            String targetPath
    ) {}

    public record DispatchStatus(
            String status,
            String note,
            boolean healthy
    ) {}
}
