package com.gamagerecruiters.marketplace.modules.booking.dto.stats;

/**
 * One provider's completed bookings in a period, with the same completion rate as {@link FulfillmentRates}:
 * completed / (completed + cancelledByProvider + refundedAfterDispute) × 100, one decimal.
 */
public record ProviderCompletion(String providerId, long completed, long cancelledByProvider,
                                 long refundedAfterDispute, Double completionRatePercent) {
}
