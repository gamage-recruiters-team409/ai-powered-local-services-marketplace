package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Repeated-cancellation rules (TL-approved penalty improvement, settings agreed with WP09):
 * counted cancellations in the last {@code window-days} (30); {@code warning-threshold} (3) → warning;
 * {@code review-threshold} (5) → flagged for Admin review, and a customer may then have at most
 * {@code customer-max-pending-when-restricted} (1) pending request for {@code customer-restriction-days} (7).
 */
@Component
public class CancellationPolicy {

    private final int windowDays;
    private final int warningThreshold;
    private final int reviewThreshold;
    private final int restrictionDays;
    private final int maxPendingWhenRestricted;

    public CancellationPolicy(@Value("${booking.cancellation.window-days:30}") int windowDays,
                              @Value("${booking.cancellation.warning-threshold:3}") int warningThreshold,
                              @Value("${booking.cancellation.review-threshold:5}") int reviewThreshold,
                              @Value("${booking.cancellation.customer-restriction-days:7}") int restrictionDays,
                              @Value("${booking.cancellation.customer-max-pending-when-restricted:1}")
                              int maxPendingWhenRestricted) {
        if (windowDays < 1 || warningThreshold < 1 || reviewThreshold < warningThreshold || restrictionDays < 0
                || maxPendingWhenRestricted < 1) {
            throw new IllegalArgumentException("Invalid booking.cancellation settings");
        }
        this.windowDays = windowDays;
        this.warningThreshold = warningThreshold;
        this.reviewThreshold = reviewThreshold;
        this.restrictionDays = restrictionDays;
        this.maxPendingWhenRestricted = maxPendingWhenRestricted;
    }

    public int windowDays() {
        return windowDays;
    }

    public Duration window() {
        return Duration.ofDays(windowDays);
    }

    public int warningThreshold() {
        return warningThreshold;
    }

    public int reviewThreshold() {
        return reviewThreshold;
    }

    public Duration restriction() {
        return Duration.ofDays(restrictionDays);
    }

    public int maxPendingWhenRestricted() {
        return maxPendingWhenRestricted;
    }
}
