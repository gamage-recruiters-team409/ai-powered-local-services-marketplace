package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

/**
 * Read-only transaction details for administrative financial reporting.
 *
 * Excludes gateway identifiers, reservation tokens and internal
 * payment processing information.
 *
 * The amount represents the original payment amount, not the
 * refund-adjusted net amount.
 *
 * The timestamp represents the payment record creation time.
 */
public record AdminTransactionResponse(
        String transactionId,
        String bookingId,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        Instant timestamp) {
}