package com.gamagerecruiters.marketplace.modules.review.moderation;

import java.util.List;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;

/**
 * The checks of one review text, computed once per review operation and passed through validation and persistence
 * (TL F1): the moderation {@code flags} (rule-based, plus {@code AI_SCORE} when AI-004 holds the text) and the
 * advisory {@code aiScore} for moderators (null when not scored).
 */
public record ReviewContentAssessment(List<ModerationFlag> flags, ReviewAiScore aiScore) {

    public ReviewContentAssessment {
        flags = flags == null ? List.of() : List.copyOf(flags);
    }

    static ReviewContentAssessment clean() {
        return new ReviewContentAssessment(List.of(), null);
    }
}
