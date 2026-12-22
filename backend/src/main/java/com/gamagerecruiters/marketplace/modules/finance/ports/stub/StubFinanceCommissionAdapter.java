package com.gamagerecruiters.marketplace.modules.finance.ports.stub;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceCommissionPort;

/**
 * Stub adapter for platform commission queries until WP07 provides platform monthly summary.
 */
@Component
public class StubFinanceCommissionAdapter implements FinanceCommissionPort {

    @Override
    public MetricValue<Object> getCommissionEarnedMonth() {
        return MetricValue.unavailable("WP07 Commission Service - Platform Monthly Summary");
    }
}
