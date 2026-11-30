package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.util.Objects;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PayoutMetric;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePayoutsPort;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutSummaryResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutQueryService;

/**
 * Real adapter for WP07 payouts summary querying {@link AdminPayoutQueryService}.
 */
@Component
public class Wp07PayoutsAdapter implements FinancePayoutsPort {

    public static final String SOURCE = "WP07 AdminPayoutQueryService";

    private final AdminPayoutQueryService adminPayoutQueryService;

    public Wp07PayoutsAdapter(AdminPayoutQueryService adminPayoutQueryService) {
        this.adminPayoutQueryService = Objects.requireNonNull(adminPayoutQueryService, "adminPayoutQueryService must not be null");
    }

    @Override
    public MetricValue<PayoutMetric> getPayoutsSummary() {
        PayoutSummaryResponse summary = adminPayoutQueryService.getSummary();
        // Pending payouts count is real from WP07.
        // nextCycle and vendorPartners are not aggregated by WP07.
        PayoutMetric metric = new PayoutMetric(
                summary.pending(),
                summary.processing(),
                summary.paid(),
                summary.failed(),
                null,
                null,
                false,
                false
        );
        return MetricValue.of(metric, SOURCE);
    }
}
