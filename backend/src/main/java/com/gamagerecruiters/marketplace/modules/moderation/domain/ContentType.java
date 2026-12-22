package com.gamagerecruiters.marketplace.modules.moderation.domain;

/**
 * The kind of content a moderation case is about. Only MESSAGE, REVIEW and LISTING are wired to an owning module that
 * can act on a HIDE decision today; PROVIDER_PROFILE and COMMENT are accepted into the queue for reporting but have no
 * owning-module action yet (a HIDE on them is rejected with CONTENT_MODERATION_UNAVAILABLE).
 */
public enum ContentType {
    MESSAGE,
    REVIEW,
    LISTING,
    PROVIDER_PROFILE,
    COMMENT
}
