package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.util.Objects;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceRefundsPort;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.PendingRefundSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

/**
 * Real adapter for WP07 pending refunds summary.
 */
@Component
@Primary
public class Wp07RefundsAdapter implements FinanceRefundsPort {

    public static final String SOURCE = "WP07 FinancialReportingFacade";

    private final FinancialReportingFacade reportingFacade;

    public Wp07RefundsAdapter(FinancialReportingFacade reportingFacade) {
        this.reportingFacade = Objects.requireNonNull(reportingFacade, "reportingFacade must not be null");
    }

    @Override
    public MetricValue<Object> getPendingRefunds() {
        PendingRefundSummary summary = reportingFacade.getPendingRefunds();
        long count = summary != null ? summary.count() : 0L;
        return MetricValue.of(count, SOURCE);
    }
}
