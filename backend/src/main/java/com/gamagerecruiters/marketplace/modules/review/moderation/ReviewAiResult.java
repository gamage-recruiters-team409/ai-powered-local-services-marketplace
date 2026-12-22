package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * One AI-004 assessment of one review text, computed once per review operation (TL F1): the advisory
 * {@code score} for moderators (null when the text could not be scored) and whether it reaches the flag threshold
 * ({@code hold}, adds the {@code AI_SCORE} flag). Nothing is cached between operations.
 */
public record ReviewAiResult(ReviewAiScore score, boolean hold) {

    private static final ReviewAiResult NONE = new ReviewAiResult(null, false);

    /** Not scored (no scorer, blank text, scoring disabled or failed): no score and no hold. */
    public static ReviewAiResult none() {
        return NONE;
    }
}
