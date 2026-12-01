package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * The moderation dashboard (GET /moderation/dashboard). Counts are over all cases; the weekly figures use the
 * Asia/Colombo week. {@code reportsPerDay} covers the last 14 Asia/Colombo days (zero-filled).
 */
public record ModerationDashboardResponse(
        long pendingCount,
        long flaggedByAi,
        long hiddenThisWeek,
        long rejectedThisWeek,
        List<DayCount> reportsPerDay,
        List<ReasonCount> reportsByReason,
        List<ModerationCaseResponse> latestPending,
        ModerationThresholdsView thresholds
) {
    /** One Asia/Colombo day and the number of cases opened that day. */
    public record DayCount(LocalDate day, long count) {
    }

    /** One reason / category and how many cases cite it. */
    public record ReasonCount(String reason, long count) {
    }
}
