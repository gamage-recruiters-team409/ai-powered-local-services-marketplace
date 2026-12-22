package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * Advisory AI-004 assessment of a review text: risk score 0–1 and the dominant category
 * (CONTACT_SHARING, ABUSE, SPAM, FRAUD or CLEAN). Shown to moderators only (BR-016).
 */
public record ReviewAiScore(double score, String category) {
}
