package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Payment timing after the provider accepts (TL-approved WP05/WP07 rule):
 * the customer has {@code booking.payment.window-minutes} (24 hours) after acceptance to start paying,
 * but never later than the grace period before the booking starts. The booking expires only after a further
 * {@code booking.payment.expiry-grace-minutes} (15), so a payment WP07 has already started can still be
 * verified; the grace never allows a new payment after the deadline.
 */
@Component
public class BookingPaymentPolicy {

    private final Duration paymentWindow;
    private final Duration expiryGrace;

    public BookingPaymentPolicy(@Value("${booking.payment.window-minutes:1440}") long windowMinutes,
                                @Value("${booking.payment.expiry-grace-minutes:15}") long graceMinutes) {
        if (windowMinutes < 1 || graceMinutes < 0) {
            throw new IllegalArgumentException("booking.payment window must be >= 1 and grace >= 0 minutes");
        }
        this.paymentWindow = Duration.ofMinutes(windowMinutes);
        this.expiryGrace = Duration.ofMinutes(graceMinutes);
    }

    /**
     * Payment deadline: {@code acceptedAt} + payment window, capped at {@code slotStart} − grace, so even a
     * payment still in its verification grace is settled (CONFIRMED or EXPIRED) before the job starts.
     */
    public Instant paymentDueAt(Instant acceptedAt, Instant slotStart) {
        Instant due = acceptedAt.plus(paymentWindow);
        if (slotStart != null) {
            Instant latest = slotStart.minus(expiryGrace);
            if (latest.isBefore(due)) {
                due = latest;
            }
        }
        return due;
    }

    /** A booking whose payment was due before this instant can be expired. */
    public Instant expireDueBefore(Instant now) {
        return now.minus(expiryGrace);
    }

    /**
     * The one timeout rule for WP05 and WP07: payment has timed out only when paymentDueAt + grace is
     * strictly before {@code now}. Used by both BookingExpiryJob (query) and markPaymentExpired.
     */
    public boolean isPaymentTimedOut(Instant paymentDueAt, Instant now) {
        return paymentDueAt != null && paymentDueAt.isBefore(expireDueBefore(now));
    }
}
