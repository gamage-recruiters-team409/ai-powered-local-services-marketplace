package com.gamagerecruiters.marketplace.modules.payment.domain;

/**
 * Durable processing states for a paid booking cancellation settlement.
 */
public enum BookingCancellationSettlementStatus {

    PENDING,

    PROCESSING,

    REFUND_PENDING,

    REQUIRES_RECONCILIATION,

    COMPLETED,

    FAILED
}