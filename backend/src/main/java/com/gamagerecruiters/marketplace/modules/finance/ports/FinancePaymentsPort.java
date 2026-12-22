package com.gamagerecruiters.marketplace.modules.finance.ports;

import java.util.List;
import java.util.Map;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PaymentPoint;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.TransactionItem;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;

public interface FinancePaymentsPort {
    MetricValue<Object> getPaymentsToday();
    MetricValue<List<PaymentPoint>> getPaymentsPerDay(String window);
    MetricValue<Map<String, Long>> getPaymentStatusDistribution();
    MetricValue<List<TransactionItem>> getRecentTransactions(int limit);
}
