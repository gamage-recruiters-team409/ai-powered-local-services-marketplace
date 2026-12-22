package com.gamagerecruiters.marketplace.modules.finance.ports.stub;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PaymentPoint;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.TransactionItem;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePaymentsPort;

/**
 * Stub adapter for payments queries until WP07 provides admin global aggregates.
 */
@Component
public class StubFinancePaymentsAdapter implements FinancePaymentsPort {

    @Override
    public MetricValue<Object> getPaymentsToday() {
        return MetricValue.unavailable("WP07 Payment Service - Daily Aggregations");
    }

    @Override
    public MetricValue<List<PaymentPoint>> getPaymentsPerDay(String window) {
        return MetricValue.unavailable("WP07 Payment Service - Time Series Aggregate");
    }

    @Override
    public MetricValue<Map<String, Long>> getPaymentStatusDistribution() {
        return MetricValue.unavailable("WP07 Payment Service - Status Distribution");
    }

    @Override
    public MetricValue<List<TransactionItem>> getRecentTransactions(int limit) {
        return MetricValue.unavailable("WP07 Payment Retrieval - Admin Global Feed");
    }
}
