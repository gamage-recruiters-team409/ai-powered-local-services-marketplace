package com.gamagerecruiters.marketplace.modules.finance.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Financial Dashboard response for WP09 Finance Console.
 * Each metric carries { value, available, source }.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FinanceDashboardResponse(
        MetricValue<Object> paymentsToday,
        MetricValue<Object> commissionEarnedMonth,
        MetricValue<Object> pendingRefunds,
        MetricValue<PayoutMetric> pendingPayouts,
        MetricValue<List<PaymentPoint>> paymentsPerDay,
        MetricValue<Map<String, Long>> paymentStatusDistribution,
        MetricValue<List<TransactionItem>> recentTransactions
) {
    public record PayoutMetric(
            long pendingCount,
            Long processingCount,
            Long paidCount,
            Long failedCount,
            String nextCycle,
            Long vendorPartnersCount,
            boolean nextCycleAvailable,
            boolean vendorPartnersAvailable
    ) {}

    public record PaymentPoint(
            String date,
            Object volume
    ) {}

    public record TransactionItem(
            String transactionId,
            String bookingRef,
            String customerDisplay,
            Object amount,
            String status,
            String date
    ) {}
}
