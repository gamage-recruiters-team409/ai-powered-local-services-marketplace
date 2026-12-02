package com.gamagerecruiters.marketplace.modules.notification.service;

/**
 * Best-effort notification boundary: never throws, never rolls back or fails the caller, skips
 * non-ACTIVE recipients, and accepts one event per recipient. Data must be display values only:
 * never tokens, links, passwords, addresses; before booking confirmation, only city or district
 * may identify a location.
 * NEW_MESSAGE deduplication is race-free only within one backend instance because its single-thread
 * save executor serialises the check and save. Multi-instance duplicate unread messages are harmless;
 * a database unique partial index and upsert are deferred until multi-instance deployment is in scope.
 */
public interface NotificationService {
    void notify(NotificationEvent event);

    /**
     * Recoverable, idempotent delivery for callers that must know the outcome (WP08 reminders).
     * <ul>
     *   <li>Saves the in-app notification synchronously in the caller's thread; the email (when allowed) is then
     *       sent asynchronously exactly like {@link #notify(NotificationEvent)}.</li>
     *   <li>{@code deliveryKey} is stored on the notification with a unique partial index, so a retry with the same
     *       key returns {@link NotificationDelivery#ALREADY_DELIVERED} and never saves or emails a duplicate.</li>
     *   <li>Same data sanitization and ACTIVE-recipient rule as {@code notify}.</li>
     *   <li>Never throws. Must not be called inside a MongoDB transaction (returns FAILED there), because a duplicate
     *       key error would abort the caller's transaction.</li>
     * </ul>
     * Default: FAILED, so lambda/no-op implementations (tests, {@code none()} notifiers) keep compiling; the real
     * {@link NotificationServiceImpl} overrides it.
     */
    default NotificationDelivery deliverOnce(NotificationEvent event, String deliveryKey) {
        return NotificationDelivery.FAILED;
    }
}
