package com.gamagerecruiters.marketplace.modules.finance.service;

import java.time.Instant;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceCommissionPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePaymentsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePayoutsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceRefundsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceReportsPort;

/**
 * Service aggregating Finance Admin dashboard and reports without performing own financial math.
 */
@Service
public class FinanceAdminService {

    private final FinancePayoutsPort payoutsPort;
    private final FinancePaymentsPort paymentsPort;
    private final FinanceCommissionPort commissionPort;
    private final FinanceRefundsPort refundsPort;
    private final FinanceReportsPort reportsPort;
    private final CategoryDisplayPort categoryDisplayPort;

    public FinanceAdminService(
            FinancePayoutsPort payoutsPort,
            FinancePaymentsPort paymentsPort,
            FinanceCommissionPort commissionPort,
            FinanceRefundsPort refundsPort,
            FinanceReportsPort reportsPort,
            CategoryDisplayPort categoryDisplayPort) {
        this.payoutsPort = Objects.requireNonNull(payoutsPort, "payoutsPort must not be null");
        this.paymentsPort = Objects.requireNonNull(paymentsPort, "paymentsPort must not be null");
        this.commissionPort = Objects.requireNonNull(commissionPort, "commissionPort must not be null");
        this.refundsPort = Objects.requireNonNull(refundsPort, "refundsPort must not be null");
        this.reportsPort = Objects.requireNonNull(reportsPort, "reportsPort must not be null");
        this.categoryDisplayPort = Objects.requireNonNull(categoryDisplayPort, "categoryDisplayPort must not be null");
    }

    public FinanceDashboardResponse getDashboard(String window) {
        String effectiveWindow = (window != null && !window.isBlank()) ? window : "14";
        return new FinanceDashboardResponse(
                paymentsPort.getPaymentsToday(),
                commissionPort.getCommissionEarnedMonth(),
                refundsPort.getPendingRefunds(),
                payoutsPort.getPayoutsSummary(),
                paymentsPort.getPaymentsPerDay(effectiveWindow),
                paymentsPort.getPaymentStatusDistribution(),
                paymentsPort.getRecentTransactions(10)
        );
    }

    public FinanceReportResponse getReport(String type, Instant from, Instant to, String category) {
        return reportsPort.getReport(type, from, to, category);
    }
}
