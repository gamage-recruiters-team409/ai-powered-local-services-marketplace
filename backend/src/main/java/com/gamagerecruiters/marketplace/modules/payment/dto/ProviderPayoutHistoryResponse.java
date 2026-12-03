package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Provider-scoped payout history with paginated records and
 * server-calculated financial summaries.
 *
 * Summary values represent all records matching the applied
 * filters, not only the currently displayed page.
 *
 * All monetary amounts are expressed in the response currency.
 */
public record ProviderPayoutHistoryResponse(
        String currency,
        Summary summary,
        List<ProviderPayoutResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    /**
     * Financial and lifecycle summary for the filtered payout history.
     *
     * Only confirmed PAID payouts contribute to totalPaidAmount.
     * PENDING and PROCESSING payouts are counted separately.
     */
    public record Summary(
            BigDecimal totalPaidAmount,
            long pendingCount,
            long processingCount,
            long failedCount) {

        /**
         * Returns the combined number of payouts awaiting
         * review or undergoing processing.
         */
        public long inReviewOrProcessingCount() {
            return Math.addExact(pendingCount, processingCount);
        }
    }
}