package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.util.List;

import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse.DayCount;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse.ReasonCount;

/**
 * Per-status moderation insights for the Reported-content tabs (FR-ADM-005). Aggregated in MongoDB over the
 * {@code moderation_cases} that match the active tab ({@code status}) and the same type/score/search filters as the
 * queue, so the charts always mirror exactly what the table lists. Nothing is fabricated: an empty tab yields a zero
 * total with a zero-filled {@code perDay} window and an empty {@code byReason}.
 *
 * <p>{@code perDay} covers the last 14 Asia/Colombo days (zero-filled) over the timestamp that matches the tab:
 * {@code createdAt} for PENDING (when the report came in) and {@code decisionAt} for HIDDEN / REJECTED (when the
 * moderator acted). {@code byReason} groups the same cases by their report reason, most-cited first.</p>
 *
 * @param status   the tab these insights describe (PENDING, HIDDEN or REJECTED); null means all statuses
 * @param total    the number of cases in this tab under the active filters
 * @param perDay   daily counts for the last 14 days (zero-filled)
 * @param byReason case counts grouped by reason, most-cited first
 */
public record ModerationInsightsResponse(
        String status,
        long total,
        List<DayCount> perDay,
        List<ReasonCount> byReason
) {
}
