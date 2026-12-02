package com.gamagerecruiters.marketplace.modules.notification.service;

/**
 * Result of {@link NotificationService#deliverOnce(NotificationEvent, String)}.
 */
public enum NotificationDelivery {
    /** The in-app notification was saved now (the email, when allowed, is sent asynchronously). */
    DELIVERED,
    /** A notification with the same delivery key was already saved earlier; nothing new was saved or emailed. */
    ALREADY_DELIVERED,
    /** The recipient is missing or not ACTIVE; nothing was saved. Retrying will not help. */
    RECIPIENT_INACTIVE,
    /** Invalid input or an unexpected error; nothing is known to be saved. The caller may retry with the same key. */
    FAILED
}
