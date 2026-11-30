package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * Trusted cancellation facts for WP07, read from the booking timeline (never from the frontend).
 *
 * @param cancelled           the booking is CANCELLED_BY_CUSTOMER or CANCELLED_BY_PROVIDER
 * @param cancelledBy         who cancelled (null when not cancelled)
 * @param cancelledFrom       the status it was cancelled from (e.g. AWAITING_PAYMENT)
 * @param cancelledAt         when it was cancelled
 * @param everConfirmed       the timeline has ever reached CONFIRMED (a payment was applied)
 * @param unpaidCancellation  cancelled AND never confirmed: no payment was ever applied to this booking, so a
 *                            late capture for it must be refunded in full and there is no penalty
 */
public record BookingCancellationInfo(
        String bookingId,
        BookingStatus status,
        boolean cancelled,
        BookingParty cancelledBy,
        BookingStatus cancelledFrom,
        Instant cancelledAt,
        boolean everConfirmed,
        boolean unpaidCancellation
) {
}
