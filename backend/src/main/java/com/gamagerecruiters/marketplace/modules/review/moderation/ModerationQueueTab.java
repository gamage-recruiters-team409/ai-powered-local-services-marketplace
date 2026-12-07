package com.gamagerecruiters.marketplace.modules.review.moderation;

/**
 * S14 queue tabs.
 * PENDING  – waiting for a decision: held by the automatic checks, or published with open user reports.
 * REMOVED  – removed by a moderator.
 * RESOLVED – a moderator decided and the review is published (published, reports dismissed or restored).
 */
public enum ModerationQueueTab {
    PENDING,
    REMOVED,
    RESOLVED
}
