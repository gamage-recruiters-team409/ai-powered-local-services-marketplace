package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;

/**
 * Immutable payout reporting row shared by administrative JSON and CSV reports.
 *
 * <p>
 * Contains persisted payout facts without exposing internal request keys
 * or operational failure details.
 * </p>
 */
public record AdminPayoutReportRow(
        String payoutId,
        String providerId,
        BigDecimal amount,
        String currency,
        PayoutStatus status,
        String transferReference,
        Instant createdAt,
        Instant updatedAt,
        Instant paidAt) {

    private static final String SUPPORTED_CURRENCY = "LKR";

    /**
     * Maps a persisted payout to a validated financial reporting row.
     */
    public static AdminPayoutReportRow from(Payout payout) {

        if (payout == null
                || isBlank(payout.getId())
                || isBlank(payout.getProviderId())
                || !SUPPORTED_CURRENCY.equals(payout.getCurrency())
                || !validAmount(payout.getAmount())
                || payout.getStatus() == null
                || payout.getCreatedAt() == null
                || payout.getUpdatedAt() == null
                || (payout.getStatus() == PayoutStatus.PAID
                        && (payout.getPaidAt() == null
                                || isBlank(payout.getTransferReference())))) {

            throw new IllegalStateException(
                    "Inconsistent payout record in financial report");
        }

        return new AdminPayoutReportRow(
                payout.getId(),
                payout.getProviderId(),
                payout.getAmount(),
                payout.getCurrency(),
                payout.getStatus(),
                payout.getTransferReference(),
                payout.getCreatedAt(),
                payout.getUpdatedAt(),
                payout.getPaidAt());
    }

    private static boolean validAmount(BigDecimal amount) {
        return amount != null
                && amount.signum() > 0
                && amount.stripTrailingZeros().scale() <= 2;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}