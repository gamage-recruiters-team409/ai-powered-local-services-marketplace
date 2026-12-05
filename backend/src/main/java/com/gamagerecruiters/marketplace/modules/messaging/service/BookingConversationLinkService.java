package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Instant;

/**
 * Integration boundary for WP05 (Booking & Scheduling) to link an existing pre-booking conversation
 * to a newly created booking/series and to record booking completion timestamps for retention tracking.
 *
 * <p>Callers inside WP05 should invoke these methods after booking creation / completion commits
 * (or best-effort after commit so messaging failures never abort a booking transaction).</p>
 */
public interface BookingConversationLinkService {

    /**
     * Links an unbooked pre-booking conversation for {@code (customerId, providerId, listingId)} (or
     * {@code (customerId, providerId)} if started from the provider's profile) to the new booking
     * or recurring series so all earlier pre-booking messages stay attached as evidence, and appends a
     * single {@code "Booking created"} system marker idempotently.
     *
     * <p>If no pre-booking conversation exists for the participants, this method is a safe no-op;
     * a booking conversation will be created when the first booking message is sent.</p>
     */
    void linkBookingToConversation(
            String bookingId,
            String seriesId,
            String listingId,
            String customerId,
            String providerId
    );

    /**
     * Records booking completion on any linked conversation so 24-month post-completion retention
     * tracking starts from {@code completedAt}.
     */
    void recordBookingCompleted(String bookingId, Instant completedAt);
}
