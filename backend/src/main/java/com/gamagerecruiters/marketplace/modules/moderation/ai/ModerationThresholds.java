package com.gamagerecruiters.marketplace.modules.moderation.ai;

/**
 * The two AI-004 decision thresholds, resolved from platform settings (group {@code ai_thresholds}) or config defaults.
 *
 * @param flag     a score at or above this queues the content for review (default 0.60)
 * @param highRisk a score at or above this marks the case urgent / high-risk (default 0.85)
 */
public record ModerationThresholds(double flag, double highRisk) {

    public boolean isFlagged(Double score) {
        return score != null && score >= flag;
    }

    public boolean isHighRisk(Double score) {
        return score != null && score >= highRisk;
    }
}
