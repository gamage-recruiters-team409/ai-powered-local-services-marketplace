package com.gamagerecruiters.marketplace.modules.booking.port;

import java.math.BigDecimal;

/**
 * Hand-over of a paid cancellation from WP05 to WP07 (agreed with WP07, 01/12/2026).
 *
 * <p>WP07 implements it with one Spring bean that calls
 * {@code BookingCancellationSettlementService.settleBookingCancellation(bookingId, refundAmount, penaltyAmount,
 * idempotencyKey)}. Until that bean exists, paid cancellations stay PENDING and are handed over as soon as it is
 * deployed (nothing is lost).</p>
 *
 * <p>Caller rules (WP05 {@code CancellationSettlementJob}): called only after the cancellation is saved, from a
 * background thread (no HTTP request, no logged-in user) and outside any transaction; {@code idempotencyKey} is
 * always {@code "cancel-" + bookingId}, so a repeated call for the same booking (retry, two job runs) is safe and
 * WP07 never creates a second settlement, refund or penalty.</p>
 */
public interface CancellationSettlementPort {

    /**
     * Returns normally when WP07 accepted (or had already accepted) the settlement. Any exception means "not
     * accepted now"; WP05 keeps the booking PENDING and tries again on a later run with the same values.
     */
    void settleBookingCancellation(String bookingId, BigDecimal refundAmount, BigDecimal penaltyAmount,
                                   String idempotencyKey);

    /** The idempotency key for a booking's cancellation settlement. */
    static String idempotencyKey(String bookingId) {
        return "cancel-" + bookingId;
    }
}
