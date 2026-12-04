package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;

/**
 * Provider-facing statement derived from persisted payout records
 * and verified earnings allocations.
 *
 * Historical values that are not recorded by the financial model
 * must not be reconstructed from current account settings.
 */
public record ProviderPayoutStatementResponse(
        String payoutId,
        String providerId,
        String payoutType,
        String currency,
        PayoutStatus status,
        Instant requestedAt,
        Instant updatedAt,
        Instant paidAt,
        List<AllocationItem> allocations,
        BigDecimal totalAllocatedAmount,
        BigDecimal requestedAmount,
        BigDecimal paidAmount,
        boolean downloadAvailable) {

    public ProviderPayoutStatementResponse {
        allocations = List.copyOf(allocations);
    }

    /**
     * The actual portion of booking earnings included in this payout.
     * This amount is not necessarily the booking's full net earnings.
     */
    public record AllocationItem(
            String bookingId,
            String paymentId,
            BigDecimal allocatedAmount) {
    }
}