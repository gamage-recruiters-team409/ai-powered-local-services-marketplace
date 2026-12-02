package com.gamagerecruiters.marketplace.modules.notification.service;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

/**
 * Defines which notification types have mandatory (locked ON) emails versus optional emails
 * and their default values (marketing/engagement-style and high-noise emails default OFF; other
 * optional emails default ON).
 */
public final class NotificationPreferencePolicy {

    public record TypeDescriptor(
            NotificationType type,
            String label,
            String description,
            String category,
            boolean mandatory,
            boolean defaultEnabled
    ) {
    }

    private static final Set<NotificationType> MANDATORY_ADDITIONAL = EnumSet.of(
            NotificationType.DISPUTE_OPENED,
            NotificationType.PAYOUT_ON_HOLD,
            NotificationType.PROVIDER_PENALTY_RECORDED
    );

    private static final Set<NotificationType> DEFAULT_OFF_OPTIONAL = EnumSet.of(
            NotificationType.REVIEW_INVITATION,
            NotificationType.NEW_MESSAGE
    );

    private static final Map<NotificationType, TypeDescriptor> DESCRIPTORS = buildDescriptors();

    private NotificationPreferencePolicy() {
    }

    public static boolean isMandatory(NotificationType type) {
        if (type == null) {
            return false;
        }
        return NotificationEmailPolicy.allows(type) || MANDATORY_ADDITIONAL.contains(type);
    }

    public static boolean defaultEmailEnabled(NotificationType type) {
        if (type == null) {
            return false;
        }
        if (isMandatory(type)) {
            return true;
        }
        return !DEFAULT_OFF_OPTIONAL.contains(type);
    }

    public static TypeDescriptor describe(NotificationType type) {
        return DESCRIPTORS.get(type);
    }

    private static Map<NotificationType, TypeDescriptor> buildDescriptors() {
        Map<NotificationType, TypeDescriptor> map = new EnumMap<>(NotificationType.class);
        for (NotificationType type : NotificationType.values()) {
            boolean mandatory = isMandatory(type);
            boolean defaultEnabled = mandatory || !DEFAULT_OFF_OPTIONAL.contains(type);
            map.put(type, new TypeDescriptor(
                    type,
                    labelFor(type),
                    descriptionFor(type),
                    categoryFor(type),
                    mandatory,
                    defaultEnabled
            ));
        }
        return Map.copyOf(map);
    }

    private static String categoryFor(NotificationType type) {
        return switch (type) {
            case PAYMENT_SUCCESSFUL, PAYMENT_FAILED, REFUND_PROCESSED, EARNINGS_AVAILABLE,
                    PAYOUT_REQUESTED, PAYOUT_PAID, PAYOUT_FAILED, PAYOUT_ON_HOLD,
                    CANCELLATION_PENALTY_APPLIED, PROVIDER_PENALTY_RECORDED -> "PAYMENT";
            case DISPUTE_OPENED, DISPUTE_OUTCOME, ISSUE_RAISED, NO_SHOW_REPORTED -> "DISPUTE";
            case VERIFICATION_APPROVED, VERIFICATION_REJECTED,
                    VERIFICATION_RESUBMISSION_REQUESTED, VERIFICATION_EXPIRED,
                    ACCOUNT_WARNING -> "SECURITY";
            case BOOKING_RESPONSE_REMINDER, COMPLETION_CONFIRM_REMINDER,
                    PROVIDER_COMPLETE_REMINDER, BOOKING_NOT_STARTED_REMINDER -> "REMINDER";
            case REVIEW_INVITATION, REVIEW_REMOVED, REVIEW_RESTORED,
                    REVIEW_PUBLISHED, REVIEW_RECEIVED, REVIEW_REPLY_POSTED -> "REVIEW";
            case NEW_MESSAGE -> "MESSAGING";
            case BOOKING_REQUEST_RECEIVED, BOOKING_WITHDRAWN, BOOKING_AUTO_DECLINED,
                    BOOKING_ACCEPTED, BOOKING_DECLINED, BOOKING_EXPIRED,
                    BOOKING_CONFIRMED, BOOKING_CANCELLED, RESCHEDULE_REQUESTED,
                    RESCHEDULE_APPROVED, RESCHEDULE_REJECTED, RESCHEDULE_EXPIRED,
                    SERVICE_COMPLETED_AWAITING_CONFIRMATION, COMPLETION_CONFIRMED,
                    CANCELLATION_WARNING -> "BOOKING";
        };
    }

    private static String labelFor(NotificationType type) {
        return switch (type) {
            case BOOKING_REQUEST_RECEIVED -> "New booking request";
            case BOOKING_WITHDRAWN -> "Booking withdrawn";
            case BOOKING_AUTO_DECLINED -> "Booking auto-declined";
            case BOOKING_ACCEPTED -> "Booking accepted";
            case BOOKING_DECLINED -> "Booking declined";
            case BOOKING_EXPIRED -> "Booking expired";
            case BOOKING_CONFIRMED -> "Booking confirmed";
            case BOOKING_CANCELLED -> "Booking cancelled";
            case BOOKING_RESPONSE_REMINDER -> "Booking response reminders";
            case RESCHEDULE_REQUESTED -> "Reschedule requested";
            case RESCHEDULE_APPROVED -> "Reschedule approved";
            case RESCHEDULE_REJECTED -> "Reschedule rejected";
            case RESCHEDULE_EXPIRED -> "Reschedule expired";
            case CANCELLATION_PENALTY_APPLIED -> "Cancellation penalty applied";
            case PAYMENT_SUCCESSFUL -> "Payment successful";
            case PAYMENT_FAILED -> "Payment failed";
            case REFUND_PROCESSED -> "Refund processed";
            case EARNINGS_AVAILABLE -> "Earnings available";
            case PAYOUT_REQUESTED -> "Payout requested";
            case PAYOUT_PAID -> "Payout paid";
            case PAYOUT_FAILED -> "Payout failed";
            case PAYOUT_ON_HOLD -> "Payout on hold";
            case PROVIDER_PENALTY_RECORDED -> "Provider penalty recorded";
            case COMPLETION_CONFIRM_REMINDER -> "Completion confirmation reminders";
            case PROVIDER_COMPLETE_REMINDER -> "Service completion reminders";
            case BOOKING_NOT_STARTED_REMINDER -> "Booking start reminders";
            case REVIEW_INVITATION -> "Review invitations";
            case VERIFICATION_APPROVED -> "Verification approved";
            case VERIFICATION_REJECTED -> "Verification rejected";
            case VERIFICATION_RESUBMISSION_REQUESTED -> "Verification resubmission required";
            case VERIFICATION_EXPIRED -> "Verification expired";
            case DISPUTE_OPENED -> "Dispute opened";
            case DISPUTE_OUTCOME -> "Dispute outcome";
            case REVIEW_REMOVED -> "Review removed";
            case REVIEW_RESTORED -> "Review restored";
            case REVIEW_PUBLISHED -> "Review published";
            case NEW_MESSAGE -> "New chat messages";
            case SERVICE_COMPLETED_AWAITING_CONFIRMATION -> "Completion awaiting confirmation";
            case COMPLETION_CONFIRMED -> "Service completion confirmed";
            case ISSUE_RAISED -> "Booking issue raised";
            case NO_SHOW_REPORTED -> "No-show reported";
            case REVIEW_RECEIVED -> "New review received";
            case REVIEW_REPLY_POSTED -> "Review reply posted";
            case ACCOUNT_WARNING -> "Account warning";
            case CANCELLATION_WARNING -> "Cancellation warning";
        };
    }

    private static String descriptionFor(NotificationType type) {
        return switch (type) {
            case BOOKING_REQUEST_RECEIVED -> "Email when a new booking request is received.";
            case BOOKING_WITHDRAWN -> "Email when a booking request is withdrawn.";
            case BOOKING_AUTO_DECLINED -> "Email when an unanswered booking request is auto-declined.";
            case BOOKING_ACCEPTED -> "Email when a provider accepts your booking request.";
            case BOOKING_DECLINED -> "Email when a booking request is declined.";
            case BOOKING_EXPIRED -> "Email when a booking request expires.";
            case BOOKING_CONFIRMED -> "Email when a booking is confirmed.";
            case BOOKING_CANCELLED -> "Email when a booking is cancelled.";
            case BOOKING_RESPONSE_REMINDER -> "Reminder emails for pending booking requests.";
            case RESCHEDULE_REQUESTED -> "Email when a booking reschedule is requested.";
            case RESCHEDULE_APPROVED -> "Email when a reschedule request is approved.";
            case RESCHEDULE_REJECTED -> "Email when a reschedule request is rejected.";
            case RESCHEDULE_EXPIRED -> "Email when a reschedule request expires.";
            case CANCELLATION_PENALTY_APPLIED -> "Email when a cancellation penalty is applied.";
            case PAYMENT_SUCCESSFUL -> "Receipts and confirmation emails for completed payments.";
            case PAYMENT_FAILED -> "Alert emails when a payment attempt fails.";
            case REFUND_PROCESSED -> "Email when a refund is processed.";
            case EARNINGS_AVAILABLE -> "Email when booking earnings become available.";
            case PAYOUT_REQUESTED -> "Email confirming a payout request.";
            case PAYOUT_PAID -> "Email when a payout has been paid.";
            case PAYOUT_FAILED -> "Alert email when a payout fails.";
            case PAYOUT_ON_HOLD -> "Email when a payout is placed on hold.";
            case PROVIDER_PENALTY_RECORDED -> "Email when a provider penalty is recorded.";
            case COMPLETION_CONFIRM_REMINDER -> "Reminder emails to confirm completed services.";
            case PROVIDER_COMPLETE_REMINDER -> "Reminder emails to mark a service as complete.";
            case BOOKING_NOT_STARTED_REMINDER -> "Reminder emails when a scheduled booking has not started.";
            case REVIEW_INVITATION -> "Optional invitation emails asking you to review a completed service.";
            case VERIFICATION_APPROVED -> "Security email when account verification is approved.";
            case VERIFICATION_REJECTED -> "Security email when account verification is rejected.";
            case VERIFICATION_RESUBMISSION_REQUESTED -> "Security email requesting verification resubmission.";
            case VERIFICATION_EXPIRED -> "Security email when verification expires.";
            case DISPUTE_OPENED -> "Email when a dispute is opened on a booking.";
            case DISPUTE_OUTCOME -> "Email when a dispute resolution outcome is issued.";
            case REVIEW_REMOVED -> "Email when a review is removed by moderation.";
            case REVIEW_RESTORED -> "Email when a review is restored after moderation.";
            case REVIEW_PUBLISHED -> "Email when your submitted review is published.";
            case NEW_MESSAGE -> "Email alert when you receive a new unread chat message.";
            case SERVICE_COMPLETED_AWAITING_CONFIRMATION -> "Email when a provider marks a service completed.";
            case COMPLETION_CONFIRMED -> "Email when service completion is confirmed.";
            case ISSUE_RAISED -> "Email when an issue is raised on a booking.";
            case NO_SHOW_REPORTED -> "Email when a no-show is reported on a booking.";
            case REVIEW_RECEIVED -> "Email when you receive a new review.";
            case REVIEW_REPLY_POSTED -> "Email when a reply is posted to your review.";
            case ACCOUNT_WARNING -> "Security email when a warning is recorded on your account.";
            case CANCELLATION_WARNING -> "Warning email regarding repeated booking cancellations.";
        };
    }
}
