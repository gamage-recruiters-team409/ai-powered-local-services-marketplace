package com.gamagerecruiters.marketplace.modules.messaging.domain;

/** Lifecycle guard preventing destructive retention cleanup from racing chat activity. */
public enum ConversationCleanupState {
    ACTIVE,
    CLAIMED
}
