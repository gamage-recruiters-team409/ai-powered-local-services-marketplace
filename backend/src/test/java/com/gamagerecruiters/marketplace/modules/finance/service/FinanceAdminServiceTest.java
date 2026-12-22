package com.gamagerecruiters.marketplace.modules.finance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PayoutMetric;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceCommissionPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePaymentsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePayoutsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceRefundsPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceReportsPort;

class FinanceAdminServiceTest {

    private FinancePayoutsPort payoutsPort;
    private FinancePaymentsPort paymentsPort;
    private FinanceCommissionPort commissionPort;
    private FinanceRefundsPort refundsPort;
    private FinanceReportsPort reportsPort;
    private CategoryDisplayPort categoryPort;
    private FinanceAdminService service;

    @BeforeEach
    void setUp() {
        payoutsPort = mock(FinancePayoutsPort.class);
        paymentsPort = mock(FinancePaymentsPort.class);
        commissionPort = mock(FinanceCommissionPort.class);
        refundsPort = mock(FinanceRefundsPort.class);
        reportsPort = mock(FinanceReportsPort.class);
        categoryPort = mock(CategoryDisplayPort.class);
        service = new FinanceAdminService(payoutsPort, paymentsPort, commissionPort, refundsPort, reportsPort, categoryPort);
    }

    @Test
    @DisplayName("Dashboard aggregates all port results, unavailable metrics have no numbers")
    void dashboardAggregatesAll() {
        PayoutMetric pm = new PayoutMetric(3, 1L, 10L, 0L, null, null, false, false);
        when(payoutsPort.getPayoutsSummary()).thenReturn(MetricValue.of(pm, "WP07"));
        when(paymentsPort.getPaymentsToday()).thenReturn(MetricValue.unavailable("WP07 Payment Service"));
        when(commissionPort.getCommissionEarnedMonth()).thenReturn(MetricValue.unavailable("WP07 Commission"));
        when(refundsPort.getPendingRefunds()).thenReturn(MetricValue.unavailable("WP07 Refund"));
        when(paymentsPort.getPaymentsPerDay(anyString())).thenReturn(MetricValue.unavailable("WP07 Payment Series"));
        when(paymentsPort.getPaymentStatusDistribution()).thenReturn(MetricValue.unavailable("WP07 Status"));
        when(paymentsPort.getRecentTransactions(10)).thenReturn(MetricValue.unavailable("WP07 Feed"));

        FinanceDashboardResponse dashboard = service.getDashboard("14");

        // Payouts are real
        assertThat(dashboard.pendingPayouts().available()).isTrue();
        assertThat(dashboard.pendingPayouts().value().pendingCount()).isEqualTo(3);

        // Everything else is stubbed unavailable
        assertThat(dashboard.paymentsToday().available()).isFalse();
        assertThat(dashboard.paymentsToday().value()).isNull();
        assertThat(dashboard.commissionEarnedMonth().available()).isFalse();
        assertThat(dashboard.commissionEarnedMonth().value()).isNull();
        assertThat(dashboard.pendingRefunds().available()).isFalse();
        assertThat(dashboard.pendingRefunds().value()).isNull();
        assertThat(dashboard.paymentsPerDay().available()).isFalse();
        assertThat(dashboard.paymentStatusDistribution().available()).isFalse();
        assertThat(dashboard.recentTransactions().available()).isFalse();
    }

    @Test
    @DisplayName("getReport delegates to reportsPort correctly")
    void reportDelegation() {
        FinanceReportResponse expected = FinanceReportResponse.unavailable("transaction", "WP07");
        when(reportsPort.getReport("transaction", null, null, null)).thenReturn(expected);

        FinanceReportResponse result = service.getReport("transaction", null, null, null);

        assertThat(result.available()).isFalse();
        assertThat(result.reportType()).isEqualTo("transaction");
    }
}
