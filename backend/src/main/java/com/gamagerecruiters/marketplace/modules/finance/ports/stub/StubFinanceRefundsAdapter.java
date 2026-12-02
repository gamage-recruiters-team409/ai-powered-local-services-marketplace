package com.gamagerecruiters.marketplace.modules.finance.ports.stub;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceRefundsPort;

/**
 * Stub adapter for refund summary queries until WP07 provides pending escrow summary.
 */
@Component
public class StubFinanceRefundsAdapter implements FinanceRefundsPort {

    @Override
    public MetricValue<Object> getPendingRefunds() {
        return MetricValue.unavailable("WP07 Refund Service - Pending Escrow Summary");
    }
}
