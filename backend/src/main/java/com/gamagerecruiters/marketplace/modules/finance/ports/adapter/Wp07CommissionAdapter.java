package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.math.BigDecimal;
import java.util.Objects;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceCommissionPort;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService.CommissionSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

/**
 * Real adapter for WP07 month-to-date recognized commission.
 */
@Component
@Primary
public class Wp07CommissionAdapter implements FinanceCommissionPort {

    public static final String SOURCE = "WP07 FinancialReportingFacade";

    private final FinancialReportingFacade reportingFacade;

    public Wp07CommissionAdapter(FinancialReportingFacade reportingFacade) {
        this.reportingFacade = Objects.requireNonNull(reportingFacade, "reportingFacade must not be null");
    }

    @Override
    public MetricValue<Object> getCommissionEarnedMonth() {
        CommissionSummary summary = reportingFacade.getMonthToDateRecognizedCommission();
        BigDecimal amount = summary != null && summary.amount() != null ? summary.amount() : BigDecimal.ZERO;
        return MetricValue.of(amount, SOURCE);
    }
}
