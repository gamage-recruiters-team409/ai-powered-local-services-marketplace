package com.gamagerecruiters.marketplace.modules.review.service;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationReason;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;

/**
 * WP08 review notifications through WP10's {@link NotificationService} (Danaja, PR #53).
 *
 * <ul>
 *   <li>REVIEW_RECEIVED – provider, when a review is published on posting.</li>
 *   <li>REVIEW_REPLY_POSTED – review author, when the provider replies.</li>
 *   <li>REVIEW_PUBLISHED / REVIEW_REMOVED / REVIEW_RESTORED – review author and provider, after a moderator decision
 *       (also when the decision comes from the WP09 Admin Console through ReviewModerationFacade; WP09 does not
 *       send these).</li>
 * </ul>
 * Only agreed data keys are sent: REVIEW_REMOVED carries {@code reason=POLICY_VIOLATION}. Never the review text.
 * NotificationService never throws; calls are guarded here as well, so a notification can never fail a review action.
 */
@Component
public class ReviewNotifier {

    private static final Logger log = LoggerFactory.getLogger(ReviewNotifier.class);

    private final NotificationService notifications;

    public ReviewNotifier(NotificationService notifications) {
        this.notifications = notifications;
    }

    /** No notifications (unit tests of the review rules). */
    public static ReviewNotifier none() {
        return new ReviewNotifier(event -> { });
    }

    public void reviewReceived(Review review) {
        send(NotificationType.REVIEW_RECEIVED, review.getProviderId(), review, Map.of());
    }

    public void replyPosted(Review review) {
        send(NotificationType.REVIEW_REPLY_POSTED, review.getCustomerId(), review, Map.of());
    }

    public void published(Review review) {
        toAuthorAndProvider(NotificationType.REVIEW_PUBLISHED, review, Map.of());
    }

    public void removed(Review review) {
        toAuthorAndProvider(NotificationType.REVIEW_REMOVED, review,
                Map.of("reason", NotificationReason.POLICY_VIOLATION.name()));
    }

    public void restored(Review review) {
        toAuthorAndProvider(NotificationType.REVIEW_RESTORED, review, Map.of());
    }

    private void toAuthorAndProvider(NotificationType type, Review review, Map<String, String> data) {
        send(type, review.getCustomerId(), review, data);
        send(type, review.getProviderId(), review, data);
    }

    private void send(NotificationType type, String recipientId, Review review, Map<String, String> data) {
        try {
            notifications.notify(new NotificationEvent(type, recipientId, review.getBookingId(), data));
        } catch (RuntimeException ex) {
            log.warn("event=REVIEW_NOTIFICATION_FAILED type={} reviewId={} cause={}",
                    type, review.getId(), ex.getClass().getSimpleName());
        }
    }
}
