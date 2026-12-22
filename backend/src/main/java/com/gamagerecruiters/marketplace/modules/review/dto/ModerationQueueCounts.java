package com.gamagerecruiters.marketplace.modules.review.dto;

/** S14 tab counts for the current filters. */
public record ModerationQueueCounts(
        long pending,
        long removed,
        long resolved
) {
}
