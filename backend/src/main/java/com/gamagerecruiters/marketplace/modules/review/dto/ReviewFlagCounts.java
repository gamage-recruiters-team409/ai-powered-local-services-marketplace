package com.gamagerecruiters.marketplace.modules.review.dto;

import java.util.Map;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;

/**
 * Review flags raised in a period, for analytics (WP10): user reports per reason, automated holds per flag
 * (one review held for two reasons counts under both flags) and the number of reviews a moderator removed.
 * Every enum value is present (0 when none), so callers never need null checks.
 */
public record ReviewFlagCounts(
        Map<ReportReason, Long> reportsByReason,
        Map<ModerationFlag, Long> automatedHoldsByFlag,
        long removedReviews
) {
}
