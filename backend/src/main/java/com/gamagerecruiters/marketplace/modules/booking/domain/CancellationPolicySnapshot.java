package com.gamagerecruiters.marketplace.modules.booking.domain;

/**
 * BR-006 / penalty settings as they were when the booking was cancelled, so a later Super Admin change of the
 * settings never changes an already cancelled booking (agreed with WP07, 01/12/2026).
 *
 * @param fullRefundBeforeHours    cancellation.fullRefundBeforeHours (100% refund at or above this many hours)
 * @param partialRefundBeforeHours cancellation.partialRefundBeforeHours (partial refund at or above this)
 * @param partialRefundPercent     cancellation.partialRefundPercent
 * @param providerPenaltyPercent   penalty.providerPercent
 */
public record CancellationPolicySnapshot(
        int fullRefundBeforeHours,
        int partialRefundBeforeHours,
        int partialRefundPercent,
        int providerPenaltyPercent
) {
}
