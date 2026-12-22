package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Money facts of a paid cancellation, calculated once by WP05 when the booking is cancelled and stored on the
 * booking (immutable afterwards except {@code settlementStatus}/{@code settlementAcceptedAt}). WP07 validates this
 * snapshot independently instead of re-reading the current settings (agreed with WP07, 01/12/2026).
 *
 * <ul>
 *   <li>{@code basisAmount}: the booking's own {@code priceSnapshot.totalPrice} (per visit for recurring bookings,
 *       before commission).</li>
 *   <li>{@code refundAmount} = basis × {@code refundPercent} / 100; {@code penaltyAmount} = basis ×
 *       {@code penaltyPercent} / 100 (provider cancellations only); both 2 decimals, HALF_UP.</li>
 *   <li>{@code hoursBeforeStart}: hours between the cancellation and the slot start, 2 decimals
 *       (negative after the start).</li>
 * </ul>
 * Null on a booking means "no paid cancellation": not cancelled, an unpaid cancellation, or a booking cancelled
 * before this snapshot existed.
 */
public record CancellationFinancialSnapshot(
        BookingParty cancelledBy,
        Instant cancelledAt,
        BigDecimal hoursBeforeStart,
        BigDecimal basisAmount,
        String currency,
        int refundPercent,
        BigDecimal refundAmount,
        int penaltyPercent,
        BigDecimal penaltyAmount,
        CancellationPolicySnapshot policy,
        CancellationSettlementStatus settlementStatus,
        Instant settlementAcceptedAt
) {
}
