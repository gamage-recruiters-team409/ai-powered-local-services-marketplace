package com.gamagerecruiters.marketplace.modules.messaging.domain;

/** Lifecycle status for durable attachment cleanup retry records. */
public enum AttachmentCleanupStatus {
    PENDING,
    COMPLETED,
    FAILED
}
