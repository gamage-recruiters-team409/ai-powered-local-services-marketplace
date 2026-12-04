package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;

/**
 * Read-only administrative representation of a persisted refund operation.
 * Internal idempotency keys, reservations and version metadata are excluded.
 */
public record AdminRefundResponse(
        String refundId,
        String paymentId,
        String bookingId,
        String disputeId,
        BigDecimal amount,
        String currency,
        RefundStatus status,
        String gatewayRefundReference,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt) {

    public static AdminRefundResponse from(RefundOperation refund) {
        return new AdminRefundResponse(
                refund.getId(),
                refund.getPaymentId(),
                refund.getBookingId(),
                refund.getDisputeId(),
                refund.getAmount(),
                refund.getCurrency(),
                refund.getStatus(),
                refund.getGatewayRefundReference(),
                refund.getCreatedAt(),
                refund.getUpdatedAt(),
                refund.getCompletedAt());
    }
}