package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;

/**
 * Financial totals across the complete filtered transaction population,
 * rather than only the currently requested page.
 *
 * Gross volume includes verified captures before completed refunds.
 * Net volume excludes completed refunds.
 * Captured commission represents the original commission snapshots
 * of verified captured payments, not settled or retained commission.
 */
public record AdminTransactionReportSummary(
        long totalTransactions,
        long capturedTransactions,
        BigDecimal grossVolume,
        BigDecimal refundVolume,
        BigDecimal netVolume,
        BigDecimal totalPlatformCommissionCaptured,
        String currency) {
}