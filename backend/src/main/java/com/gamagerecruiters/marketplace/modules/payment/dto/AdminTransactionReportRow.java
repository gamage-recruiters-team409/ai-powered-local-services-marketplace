package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

/**
 * Read-only transaction details for administrative financial reporting.
 *
 * Payment method may be null when no verified method is available.
 * Gross amount and commission represent the original payment snapshots.
 * Internal gateway references and reservation tokens are not exposed.
 */
public record AdminTransactionReportRow(
        String transactionId,
        String bookingId,
        String customerId,
        String providerId,
        BigDecimal grossAmount,
        BigDecimal refundedAmount,
        String currency,
        String paymentMethod,
        BigDecimal platformCommissionFee,
        PaymentStatus status,
        Instant createdAt,
        Instant paidAt) {
}