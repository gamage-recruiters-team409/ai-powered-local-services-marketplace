package com.gamagerecruiters.marketplace.modules.review.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;

/**
 * The provider's reply ("comment") to a review, as the moderator sees it (WP09 Admin Console).
 * The reply is identified by its review: {@code reviewId} is the comment id.
 * Send {@code moderationRevision} back with a hide/restore decision (optimistic concurrency).
 */
public record ModerationReplyResponse(
        String reviewId,
        String providerId,
        String providerName,
        String customerId,
        String customerName,
        ReviewStatus reviewStatus,
        String reviewComment,
        String text,
        Instant repliedAt,
        boolean hidden,
        Instant hiddenAt,
        String hiddenBy,
        RemovalReason hiddenReason,
        long moderationRevision
) {
}
