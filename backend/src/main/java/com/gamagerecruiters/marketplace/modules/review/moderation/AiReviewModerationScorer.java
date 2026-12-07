package com.gamagerecruiters.marketplace.modules.review.moderation;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.moderation.ai.AiAssessment;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiModerationScorer;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * WP08 side of AI-004 for reviews: asks the WP09 {@link AiModerationScorer} (PII redaction, rule-based or model
 * adapter, interaction log, feature flag) for a REVIEW score.
 *
 * <ul>
 *   <li>{@code score}: the advisory score and category, stored on the review and shown to moderators.</li>
 *   <li>{@code hold}: true when the score reaches the configured AI-004 flag threshold
 *       ({@code ai_flag_threshold}, default 0.60) – the review is held with the {@code AI_SCORE} flag. It never
 *       removes or publishes anything (BR-016).</li>
 * </ul>
 * Stateless (TL F1): each call scores the text with the current WP09 pipeline and nothing is cached between calls.
 * The review flow calls it once per operation ({@link ReviewContentChecker#assess}) and passes the result on.
 * Without the WP09 scorer bean, or when scoring is disabled or fails, there is no score and nothing is held.
 */
@Component
public class AiReviewModerationScorer implements ReviewModerationScorer {

    private final ObjectProvider<AiModerationScorer> aiScorer;

    public AiReviewModerationScorer(ObjectProvider<AiModerationScorer> aiScorer) {
        this.aiScorer = aiScorer;
    }

    @Override
    public ReviewAiResult assess(String reviewText) {
        if (reviewText == null || reviewText.isBlank()) {
            return ReviewAiResult.none();
        }
        AiModerationScorer scorer = aiScorer.getIfAvailable();
        if (scorer == null) {
            return ReviewAiResult.none();
        }
        AiAssessment assessment = scorer.score(reviewText, ContentType.REVIEW);
        if (assessment == null || !assessment.scored() || assessment.score() == null) {
            return ReviewAiResult.none();
        }
        String category = assessment.signals() == null ? null : assessment.signals().intentLabel();
        ReviewAiScore score = new ReviewAiScore(assessment.score(), category);
        return new ReviewAiResult(score, scorer.thresholds().isFlagged(assessment.score()));
    }
}
