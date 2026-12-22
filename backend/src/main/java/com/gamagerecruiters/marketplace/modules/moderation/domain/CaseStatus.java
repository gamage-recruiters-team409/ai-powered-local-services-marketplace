package com.gamagerecruiters.marketplace.modules.moderation.domain;

/**
 * Lifecycle of a moderation case. A case opens PENDING; a moderator decision moves it to HIDDEN (content taken down by
 * the owning module) or REJECTED (report not upheld, content stays visible). Terminal states are never reopened.
 */
public enum CaseStatus {
    PENDING,
    HIDDEN,
    REJECTED
}
