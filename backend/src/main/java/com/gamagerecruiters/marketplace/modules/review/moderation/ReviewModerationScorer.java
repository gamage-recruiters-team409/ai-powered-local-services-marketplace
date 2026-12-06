package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * Optional extra moderation check (AI-004 moderation score, owned by WP09).
 *
 * <p>When a Spring bean implementing this interface exists, the review checks call it for every posted or edited
 * review text. If it returns {@code true}, the review is held as AWAITING_MODERATION with the
 * {@code AI_SCORE} flag for a moderator to decide. The score can only hold a review; it never removes or
 * publishes one (BR-016). Without a bean, only the rule-based checks run.
 *
 * <p>If the scorer throws, the error is logged and the review continues with the rule-based result, so posting a
 * review never fails because the AI service is unavailable. Implementations should be fast (they run inside
 * the review request) and must not log the review text.
 */
public interface ReviewModerationScorer {

    /** True when the (non-blank) review text should be held for a moderator. */
    boolean shouldHold(String reviewText);

    /**
     * The advisory score shown to moderators (S14 "AI score", S15 "AI assist"), or null when the text could not be
     * scored. Implementations that only decide holds may keep this default.
     */
    default ReviewAiScore score(String reviewText) {
        return null;
    }
}
