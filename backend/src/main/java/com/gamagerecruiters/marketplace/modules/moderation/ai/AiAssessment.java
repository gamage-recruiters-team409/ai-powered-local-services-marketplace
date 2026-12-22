package com.gamagerecruiters.marketplace.modules.moderation.ai;

import com.gamagerecruiters.marketplace.modules.moderation.domain.AiSignals;

/**
 * The result of attempting to score content. When {@code scored} is false the queue still works with no score
 * (SRS 12.6 fallback): {@code score} and {@code signals} are null.
 *
 * @param scored  true when a valid score was produced
 * @param score   advisory risk score 0..1, or null when not scored
 * @param signals advisory signals, or null when not scored
 */
public record AiAssessment(boolean scored, Double score, AiSignals signals, String path) {

    public AiAssessment(boolean scored, Double score, AiSignals signals) {
        this(scored, score, signals, null);
    }

    public static AiAssessment notScored() {
        return new AiAssessment(false, null, null, null);
    }

    public static AiAssessment of(double score, AiSignals signals) {
        return new AiAssessment(true, score, signals, null);
    }

    public static AiAssessment of(double score, AiSignals signals, String path) {
        return new AiAssessment(true, score, signals, path);
    }
}
