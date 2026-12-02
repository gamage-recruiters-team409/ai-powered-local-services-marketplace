package com.gamagerecruiters.marketplace.modules.completion.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationDelivery;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

/**
 * WP08 service-completion notifications through WP10's {@link NotificationService} (Danaja, PR #53).
 *
 * <p>Data uses only the agreed keys ({@code bookingStatus}, {@code slotStart}); the booking ID goes in the event's
 * own field. NotificationService is best-effort: it never throws, and inside a transaction it saves after commit,
 * so a rolled-back action never notifies. Calls are still guarded here, so a notification can never fail a
 * completion action.
 */
@Component
public class CompletionNotifier {

    private static final Logger log = LoggerFactory.getLogger(CompletionNotifier.class);

    private final NotificationService notifications;

    public CompletionNotifier(NotificationService notifications) {
        this.notifications = notifications;
    }

    /** No notifications (unit tests of the completion rules). */
    public static CompletionNotifier none() {
        return new CompletionNotifier(event -> { });
    }

    /** Provider marked the service completed: the customer is asked to confirm. */
    public void serviceCompleted(BookingParticipants booking) {
        send(NotificationType.SERVICE_COMPLETED_AWAITING_CONFIRMATION, booking.customerId(), booking,
                BookingStatus.COMPLETION_PENDING);
    }

    /** Customer confirmed (or the 48-hour auto-confirm ran): the provider is told. */
    public void completionConfirmed(BookingParticipants booking) {
        send(NotificationType.COMPLETION_CONFIRMED, booking.providerId(), booking, BookingStatus.COMPLETED);
    }

    /** Customer raised an issue and no dispute case could be opened: the provider is told. */
    public void issueRaised(BookingParticipants booking) {
        send(NotificationType.ISSUE_RAISED, booking.providerId(), booking, BookingStatus.DISPUTED);
    }

    /** A no-show was reported and no dispute case could be opened: the other party is told. */
    public void noShowReported(BookingParticipants booking, String reporterId) {
        String otherParty = reporterId != null && reporterId.equals(booking.providerId())
                ? booking.customerId()
                : booking.providerId();
        send(NotificationType.NO_SHOW_REPORTED, otherParty, booking, BookingStatus.DISPUTED);
    }

    /**
     * A scheduled WP08 reminder (CompletionReminderService), with the booking's current status. Uses WP06's
     * recoverable {@code deliverOnce}: the same {@code deliveryKey} never creates a second notification, and the
     * result tells the scheduler whether to retry. Never throws.
     */
    public NotificationDelivery reminder(NotificationType type, String recipientId, String bookingId,
                                         BookingStatus status, Instant slotStart, String deliveryKey) {
        try {
            NotificationDelivery result = notifications.deliverOnce(
                    new NotificationEvent(type, recipientId, bookingId, data(status, slotStart)), deliveryKey);
            return result == null ? NotificationDelivery.FAILED : result;
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_REMINDER_DELIVERY_FAILED type={} bookingId={} cause={}",
                    type, bookingId, ex.getClass().getSimpleName());
            return NotificationDelivery.FAILED;
        }
    }

    private static Map<String, String> data(BookingStatus status, Instant slotStart) {
        Map<String, String> data = new LinkedHashMap<>();
        if (status != null) {
            data.put("bookingStatus", status.name());
        }
        if (slotStart != null) {
            data.put("slotStart", slotStart.toString());
        }
        return data;
    }

    private void send(NotificationType type, String recipientId, BookingParticipants booking, BookingStatus status) {
        send(type, recipientId, booking.bookingId(), status, booking.slotStart());
    }

    private void send(NotificationType type, String recipientId, String bookingId, BookingStatus status,
                      Instant slotStart) {
        try {
            notifications.notify(new NotificationEvent(type, recipientId, bookingId, data(status, slotStart)));
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_NOTIFICATION_FAILED type={} bookingId={} cause={}",
                    type, bookingId, ex.getClass().getSimpleName());
        }
    }
}
