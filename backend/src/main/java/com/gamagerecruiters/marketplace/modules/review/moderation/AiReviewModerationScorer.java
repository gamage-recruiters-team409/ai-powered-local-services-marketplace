package com.gamagerecruiters.marketplace.modules.review.moderation;

import java.util.Objects;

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
 *   <li>{@link #score}: the advisory score and category, stored on the review and shown to moderators.</li>
 *   <li>{@link #shouldHold}: true when the score reaches the configured AI-004 flag threshold
 *       ({@code ai_flag_threshold}, default 0.60) – the review is held with the {@code AI_SCORE} flag. It never
 *       removes or publishes anything (BR-016).</li>
 * </ul>
 * The review flow asks both for the same text; the last result per thread is reused, so the text is scored once.
 * Without the WP09 scorer bean, or when scoring is disabled or fails, there is no score and nothing is held.
 */
@Component
public class AiReviewModerationScorer implements ReviewModerationScorer {

    private record Cached(String text, ReviewAiScore score) {
    }

    private final ObjectProvider<AiModerationScorer> aiScorer;
    private final ThreadLocal<Cached> last = new ThreadLocal<>();

    public AiReviewModerationScorer(ObjectProvider<AiModerationScorer> aiScorer) {
        this.aiScorer = aiScorer;
    }

    @Override
    public boolean shouldHold(String reviewText) {
        ReviewAiScore score = score(reviewText);
        AiModerationScorer scorer = aiScorer.getIfAvailable();
        return score != null && scorer != null && scorer.thresholds().isFlagged(score.score());
    }

    @Override
    public ReviewAiScore score(String reviewText) {
        if (reviewText == null || reviewText.isBlank()) {
            return null;
        }
        Cached cached = last.get();
        if (cached != null && Objects.equals(cached.text(), reviewText)) {
            return cached.score();
        }
        AiModerationScorer scorer = aiScorer.getIfAvailable();
        ReviewAiScore result = null;
        if (scorer != null) {
            AiAssessment assessment = scorer.score(reviewText, ContentType.REVIEW);
            if (assessment != null && assessment.scored() && assessment.score() != null) {
                String category = assessment.signals() == null ? null : assessment.signals().intentLabel();
                result = new ReviewAiScore(assessment.score(), category);
            }
        }
        last.set(new Cached(reviewText, result));
        return result;
    }
}
