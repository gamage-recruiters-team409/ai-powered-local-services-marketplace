package com.gamagerecruiters.marketplace.modules.finance.ports;

import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;

public interface FinanceCommissionPort {
    MetricValue<Object> getCommissionEarnedMonth();
}
