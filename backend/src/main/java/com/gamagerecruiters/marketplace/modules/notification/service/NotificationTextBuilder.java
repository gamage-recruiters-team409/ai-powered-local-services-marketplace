package com.gamagerecruiters.marketplace.modules.notification.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationReason;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

@Component
public class NotificationTextBuilder {
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Colombo");
    private static final DateTimeFormatter BOOKING_DATE_TIME =
            DateTimeFormatter.ofPattern("EEE, d MMM, h:mm a", Locale.ENGLISH).withZone(DISPLAY_ZONE);

    public NotificationText build(NotificationType type, Map<String, String> data) {
        String title = switch (type) {
            case BOOKING_REQUEST_RECEIVED -> "New booking request"; case BOOKING_WITHDRAWN -> "Booking withdrawn";
            case BOOKING_AUTO_DECLINED -> "Booking auto-declined"; case BOOKING_ACCEPTED -> "Booking accepted";
            case BOOKING_DECLINED -> "Booking declined"; case BOOKING_EXPIRED -> "Booking expired";
            case BOOKING_CONFIRMED -> "Booking confirmed"; case BOOKING_CANCELLED -> "Booking cancelled";
            case BOOKING_RESPONSE_REMINDER -> "Booking response reminder"; case RESCHEDULE_REQUESTED -> "Reschedule requested";
            case RESCHEDULE_APPROVED -> "Reschedule approved"; case RESCHEDULE_REJECTED -> "Reschedule rejected";
            case RESCHEDULE_EXPIRED -> "Reschedule expired"; case CANCELLATION_PENALTY_APPLIED -> "Cancellation penalty applied";
            case PAYMENT_SUCCESSFUL -> "Payment successful"; case PAYMENT_FAILED -> "Payment failed";
            case REFUND_PROCESSED -> "Refund processed"; case EARNINGS_AVAILABLE -> "Earnings available";
            case PAYOUT_REQUESTED -> "Payout requested"; case PAYOUT_PAID -> "Payout paid";
            case PAYOUT_FAILED -> "Payout failed"; case PAYOUT_ON_HOLD -> "Payout on hold";
            case PROVIDER_PENALTY_RECORDED -> "Provider penalty recorded"; case COMPLETION_CONFIRM_REMINDER -> "Completion confirmation reminder";
            case PROVIDER_COMPLETE_REMINDER -> "Service completion reminder"; case BOOKING_NOT_STARTED_REMINDER -> "Booking not started";
            case REVIEW_INVITATION -> "Share your review"; case VERIFICATION_APPROVED -> "Verification approved";
            case VERIFICATION_REJECTED -> "Verification rejected"; case VERIFICATION_RESUBMISSION_REQUESTED -> "Verification resubmission required";
            case VERIFICATION_EXPIRED -> "Verification expired"; case DISPUTE_OPENED -> "Dispute opened";
            case DISPUTE_OUTCOME -> "Dispute outcome available"; case REVIEW_REMOVED -> "Review removed";
            case REVIEW_RESTORED -> "Review restored"; case REVIEW_PUBLISHED -> "Review published"; case NEW_MESSAGE -> "New message";
            case SERVICE_COMPLETED_AWAITING_CONFIRMATION -> "Completion confirmation needed"; case COMPLETION_CONFIRMED -> "Completion confirmed";
            case ISSUE_RAISED -> "Issue raised"; case NO_SHOW_REPORTED -> "No-show reported";
            case REVIEW_RECEIVED -> "Review received"; case REVIEW_REPLY_POSTED -> "Review reply posted";
            case ACCOUNT_WARNING -> "Account warning";
            case CANCELLATION_WARNING -> "Cancellation warning";
        };
        String message = switch (type) {
            case BOOKING_REQUEST_RECEIVED -> "You received a new booking request."; case BOOKING_WITHDRAWN -> "A booking request was withdrawn.";
            case BOOKING_AUTO_DECLINED -> "A booking request was automatically declined."; case BOOKING_ACCEPTED -> "Your booking request was accepted.";
            case BOOKING_DECLINED -> "Your booking request was declined."; case BOOKING_EXPIRED -> "Your booking request expired.";
            case BOOKING_CONFIRMED -> "Your booking is confirmed."; case BOOKING_CANCELLED -> "Your booking was cancelled.";
            case BOOKING_RESPONSE_REMINDER -> "Please respond to your pending booking request."; case RESCHEDULE_REQUESTED -> "A reschedule was requested.";
            case RESCHEDULE_APPROVED -> "Your reschedule was approved."; case RESCHEDULE_REJECTED -> "Your reschedule was rejected.";
            case RESCHEDULE_EXPIRED -> "Your reschedule request expired."; case CANCELLATION_PENALTY_APPLIED -> "A cancellation penalty was applied.";
            case PAYMENT_SUCCESSFUL -> "Your payment was successful."; case PAYMENT_FAILED -> "Your payment failed.";
            case REFUND_PROCESSED -> "Your refund was processed."; case EARNINGS_AVAILABLE -> "Your earnings are available.";
            case PAYOUT_REQUESTED -> "Your payout was requested."; case PAYOUT_PAID -> "Your payout was paid.";
            case PAYOUT_FAILED -> "Your payout failed."; case PAYOUT_ON_HOLD -> "Your payout is on hold.";
            case PROVIDER_PENALTY_RECORDED -> "A provider penalty was recorded."; case COMPLETION_CONFIRM_REMINDER -> "Please confirm service completion.";
            case PROVIDER_COMPLETE_REMINDER -> "Please mark the service as complete."; case BOOKING_NOT_STARTED_REMINDER -> "Your booking has not started.";
            case REVIEW_INVITATION -> "Please share your experience in a review."; case VERIFICATION_APPROVED -> "Your verification was approved.";
            case VERIFICATION_REJECTED -> "Your verification was rejected."; case VERIFICATION_RESUBMISSION_REQUESTED -> "Please resubmit your verification.";
            case VERIFICATION_EXPIRED -> "Your verification expired."; case DISPUTE_OPENED -> "A dispute was opened.";
            case DISPUTE_OUTCOME -> "A dispute outcome is available."; case REVIEW_REMOVED -> "Your review was removed.";
            case REVIEW_RESTORED -> "Your review was restored."; case REVIEW_PUBLISHED -> "Your review was published."; case NEW_MESSAGE -> "You received a new message.";
            case SERVICE_COMPLETED_AWAITING_CONFIRMATION -> "Please confirm that the service was completed."; case COMPLETION_CONFIRMED -> "Service completion was confirmed.";
            case ISSUE_RAISED -> "An issue was raised for your booking."; case NO_SHOW_REPORTED -> "A no-show was reported for your booking.";
            case REVIEW_RECEIVED -> "You received a new review."; case REVIEW_REPLY_POSTED -> "A reply to your review was posted.";
            case ACCOUNT_WARNING -> "A warning was recorded on your account.";
            case CANCELLATION_WARNING -> "You have cancelled several bookings recently. Repeated cancellations can lead to penalties or limits on your account.";
        };
        return new NotificationText(title, isBookingNotification(type)
                ? bookingDetails(message, data)
                : message + details(data));
    }

    private String details(Map<String, String> data) {
        if (data == null) return "";
        StringBuilder result = new StringBuilder();
        append(result, "district", data.get("district")); append(result, "slotStart", data.get("slotStart"));
        append(result, "reference", data.get("reference"));
        NotificationReason.fromCode(data.get("reason")).ifPresent(reason -> append(result, "reason", reason.label()));
        return result.toString();
    }

    private String bookingDetails(String message, Map<String, String> data) {
        if (data == null) return message;

        String dateTime = formatBookingDateTime(data.get("slotStart"));
        String district = data.get("district");
        boolean hasDistrict = district != null && !district.isBlank();
        StringBuilder result = new StringBuilder(message);
        if (dateTime != null || hasDistrict) {
            if (result.length() > 0 && result.charAt(result.length() - 1) == '.') {
                result.setLength(result.length() - 1);
            }
            if (dateTime != null) {
                result.append(" for ").append(dateTime);
            }
            if (hasDistrict) {
                result.append(dateTime == null ? " in " : " (").append(district);
                if (dateTime != null) {
                    result.append(')');
                }
            }
            result.append('.');
        }

        String reference = data.get("reference");
        if (reference != null && !reference.isBlank()) {
            result.append(" Booking reference: ").append(reference).append('.');
        }
        NotificationReason.fromCode(data.get("reason"))
                .ifPresent(reason -> result.append(" Reason: ").append(reason.label()).append('.'));
        return result.toString();
    }

    private String formatBookingDateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return BOOKING_DATE_TIME.format(Instant.parse(value));
        } catch (DateTimeParseException notInstant) {
            try {
                return BOOKING_DATE_TIME.format(OffsetDateTime.parse(value).toInstant());
            } catch (DateTimeParseException malformed) {
                return null;
            }
        }
    }

    private boolean isBookingNotification(NotificationType type) {
        return switch (type) {
            case BOOKING_REQUEST_RECEIVED, BOOKING_WITHDRAWN, BOOKING_AUTO_DECLINED, BOOKING_ACCEPTED,
                    BOOKING_DECLINED, BOOKING_EXPIRED, BOOKING_CONFIRMED, BOOKING_CANCELLED,
                    BOOKING_RESPONSE_REMINDER, RESCHEDULE_REQUESTED, RESCHEDULE_APPROVED, RESCHEDULE_REJECTED,
                    RESCHEDULE_EXPIRED, CANCELLATION_PENALTY_APPLIED, COMPLETION_CONFIRM_REMINDER,
                    PROVIDER_COMPLETE_REMINDER, BOOKING_NOT_STARTED_REMINDER,
                    SERVICE_COMPLETED_AWAITING_CONFIRMATION, COMPLETION_CONFIRMED, ISSUE_RAISED,
                    NO_SHOW_REPORTED -> true;
            default -> false;
        };
    }

    private void append(StringBuilder result, String name, String value) { if (value != null && !value.isBlank()) result.append(' ').append(name).append(": ").append(value).append('.'); }
}
