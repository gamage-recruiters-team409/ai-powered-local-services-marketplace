package com.gamagerecruiters.marketplace.modules.review.moderation;

import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReplyResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewDetailResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;

/**
 * Public review-moderation API for other modules (WP09 Admin Console "Reported content").
 *
 * <p>Every decision goes through the same rules as the WP08 moderation screens (S14–S16): the caller sends the
 * review's {@code moderationRevision} it showed to the moderator, and a decision based on an older state is
 * rejected with 409 REVIEW_UPDATE_CONFLICT. Each decision is recorded in the review's moderation history,
 * closes open reports and recalculates the stored ratings. WP08 sends the REVIEW_REMOVED / REVIEW_RESTORED
 * notifications; callers must not send them.
 *
 * <p>Role checks are the caller's job, with the shared admin access policy: MODERATOR decides, SUPER_ADMIN is
 * view-only (the same rule as {@code ReviewModerationAccess}).
 */
public interface ReviewModerationFacade {

    /**
     * The review as the moderator sees it: text, rating, status, author (customerId / customerName),
     * target (providerId / providerName, listingId, bookingId), automated flags, open reports, history and
     * {@code moderationRevision}. 404 REVIEW_NOT_FOUND for an unknown id.
     */
    ModerationReviewDetailResponse getReviewForModeration(String reviewId);

    /**
     * Hides (removes) a held or published review. The reason label is shown to the review's author.
     *
     * @param note     optional internal note (max 500 characters)
     * @param revision the {@code moderationRevision} the moderator saw; required (400 MODERATION_REVISION_REQUIRED)
     * @throws com.gamagerecruiters.marketplace.common.exception.ResourceConflictException
     *         409 REVIEW_UPDATE_CONFLICT (decided meanwhile) or REVIEW_ALREADY_REMOVED
     */
    ModerationReviewResponse hideReview(String moderatorId, String reviewId, RemovalReason reasonCode, String note,
                                        Long revision);

    /**
     * Restores (un-hides) a removed review: REMOVED -> PUBLISHED, the removal reason is cleared.
     *
     * @param note     optional internal note (max 500 characters)
     * @param revision the {@code moderationRevision} the moderator saw; required (400 MODERATION_REVISION_REQUIRED)
     * @throws com.gamagerecruiters.marketplace.common.exception.ResourceConflictException
     *         409 REVIEW_UPDATE_CONFLICT (decided meanwhile) or REVIEW_NOT_REMOVED
     */
    ModerationReviewResponse restoreReview(String moderatorId, String reviewId, String note, Long revision);

    // ------------------------------------------------------------------ provider replies ("comments")
    // A review has at most one provider reply, so the reply is identified by its review id (commentId = reviewId).
    // Hiding a reply does not change the review, its status or the ratings; it uses the same moderationRevision.
    // No notification is sent for reply decisions.

    /**
     * The provider's reply with its review context and {@code moderationRevision}.
     * 404 REVIEW_NOT_FOUND for an unknown id, 404 REPLY_NOT_FOUND when the review has no reply.
     */
    ModerationReplyResponse getReplyForModeration(String reviewId);

    /**
     * Hides the provider's reply: customers and public pages no longer see it and the provider cannot change it.
     * The text is kept for the moderation history.
     *
     * @param note     optional internal note (max 500 characters)
     * @param revision the {@code moderationRevision} the moderator saw; required (400 MODERATION_REVISION_REQUIRED)
     * @throws com.gamagerecruiters.marketplace.common.exception.ResourceConflictException
     *         409 REVIEW_UPDATE_CONFLICT (changed meanwhile) or REPLY_ALREADY_HIDDEN
     */
    ModerationReplyResponse hideReply(String moderatorId, String reviewId, RemovalReason reasonCode, String note,
                                      Long revision);

    /**
     * Shows a hidden reply again.
     *
     * @param note     optional internal note (max 500 characters)
     * @param revision the {@code moderationRevision} the moderator saw; required (400 MODERATION_REVISION_REQUIRED)
     * @throws com.gamagerecruiters.marketplace.common.exception.ResourceConflictException
     *         409 REVIEW_UPDATE_CONFLICT (changed meanwhile) or REPLY_NOT_HIDDEN
     */
    ModerationReplyResponse restoreReply(String moderatorId, String reviewId, String note, Long revision);
}
