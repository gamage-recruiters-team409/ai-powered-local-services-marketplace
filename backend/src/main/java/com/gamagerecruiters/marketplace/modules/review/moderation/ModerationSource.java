package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * Why a review came to the moderators (S14 "Source").
 * RULE_CHECK  – a rule-based check (contact details, link, blocked words).
 * AI_SCORE    – held only by the AI-004 score.
 * USER_REPORT – not held by any check; it came in through user reports.
 * REPLY_CHECK – the provider's reply is held by the automatic checks.
 * ALL is the filter value for "any source".
 */
public enum ModerationSource {
    ALL,
    RULE_CHECK,
    AI_SCORE,
    USER_REPORT,
    REPLY_CHECK
}
