package com.gamagerecruiters.marketplace.modules.booking.domain;

/**
 * Hand-over state of a paid cancellation to WP07.
 * PENDING: the cancellation and its financial snapshot are saved, WP07 has not accepted the settlement yet.
 * ACCEPTED: WP07 settleBookingCancellation(...) accepted it (refund / penalty processing is then WP07's).
 */
public enum CancellationSettlementStatus {
    PENDING,
    ACCEPTED
}
