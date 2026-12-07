package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * Optional extra moderation check (AI-004 moderation score, owned by WP09).
 *
 * <p>When a Spring bean implementing this interface exists, the review checks call it once for every posted or
 * edited review text (and provider reply). A {@code hold} result holds the review as AWAITING_MODERATION with the
 * {@code AI_SCORE} flag for a moderator to decide. The score can only hold a review; it never removes or
 * publishes one (BR-016). Without a bean, only the rule-based checks run.
 *
 * <p>Implementations must be stateless: every call runs the current scoring pipeline (model configuration, feature
 * flag, interaction log) and nothing – neither the text nor the result – is kept after the call returns (TL F1).
 * If the scorer throws, the error is logged and the review continues with the rule-based result, so posting a
 * review never fails because the AI service is unavailable. Implementations must not log the review text.
 */
public interface ReviewModerationScorer {

    /** The assessment of a non-blank text; {@link ReviewAiResult#none()} when it could not be scored. */
    ReviewAiResult assess(String reviewText);
}
