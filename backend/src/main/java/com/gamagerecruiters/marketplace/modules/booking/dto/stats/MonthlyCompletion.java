package com.gamagerecruiters.marketplace.modules.booking.dto.stats;

import java.time.YearMonth;

/**
 * Platform outcomes for bookings whose slot starts in {@code month} (Asia/Colombo), with the same completion rate
 * as {@link FulfillmentRates}; {@code completionRatePercent} is null when the month has no finished outcomes.
 */
public record MonthlyCompletion(YearMonth month, long completed, long cancelledByProvider,
                                long refundedAfterDispute, Double completionRatePercent) {
}
