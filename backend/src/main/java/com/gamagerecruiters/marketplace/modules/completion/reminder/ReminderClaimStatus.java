package com.gamagerecruiters.marketplace.modules.completion.reminder;

/** State of one reminder (type + booking + recipient). Only PENDING can be attempted again. */
public enum ReminderClaimStatus {
    /** Claimed; not yet known to be delivered. Retried after {@code availableAt} (lease expiry or backoff). */
    PENDING,
    /** WP06 saved the notification (now or in an earlier, interrupted attempt). */
    SENT,
    /** The recipient is missing or not active; retrying will not help. */
    SKIPPED,
    /** Delivery failed {@link ReminderClaims#MAX_ATTEMPTS} times; given up and logged. */
    FAILED;

    public boolean finished() {
        return this != PENDING;
    }
}
