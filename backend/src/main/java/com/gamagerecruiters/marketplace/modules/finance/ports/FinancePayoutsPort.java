package com.gamagerecruiters.marketplace.modules.finance.ports;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PayoutMetric;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;

public interface FinancePayoutsPort {
    MetricValue<PayoutMetric> getPayoutsSummary();
}
