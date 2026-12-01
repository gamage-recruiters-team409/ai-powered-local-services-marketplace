package com.gamagerecruiters.marketplace.modules.booking.dto.stats;

import java.time.LocalDate;

/**
 * Platform booking outcomes for bookings whose slot starts between {@code from} and {@code to} (inclusive,
 * Asia/Colombo days). Every booking is counted once, by its current status.
 *
 * <ul>
 *   <li>{@code cancelledByProvider}: provider cancelled after the booking was confirmed (counts against the
 *       provider). {@code providerWithdrawnBeforePayment}: provider cancelled before payment (C-01, no penalty,
 *       not counted against the provider).</li>
 *   <li>{@code refundedAfterDispute}: dispute ended REFUNDED or PARTIALLY_REFUNDED (includes no-show disputes).
 *       {@code openDisputes}: still DISPUTED, so not in the rate yet.</li>
 *   <li>{@code completionRatePercent} = completed / (completed + cancelledByProvider + refundedAfterDispute) × 100,
 *       one decimal; {@code null} when that total is 0. Customer cancellations, declines and expired requests are
 *       not the provider's failure and are not in the rate.</li>
 * </ul>
 */
public record FulfillmentRates(LocalDate from, LocalDate to, long totalBookings, long completed,
                               long cancelledByCustomer, long cancelledByProvider,
                               long providerWithdrawnBeforePayment, long declined, long expired,
                               long refundedAfterDispute, long openDisputes, Double completionRatePercent) {
}
