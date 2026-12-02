package com.gamagerecruiters.marketplace.modules.finance.ports.stub;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PaymentPoint;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.TransactionItem;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;

class StubFinancePortsTest {

    @Test
    @DisplayName("StubFinancePaymentsAdapter: all metrics are unavailable with correct source names")
    void paymentsStub() {
        StubFinancePaymentsAdapter payments = new StubFinancePaymentsAdapter();

        assertThat(payments.getPaymentsToday().available()).isFalse();
        assertThat(payments.getPaymentsToday().source()).contains("WP07 Payment Service");
        assertThat(payments.getPaymentsToday().value()).isNull();

        MetricValue<List<PaymentPoint>> series = payments.getPaymentsPerDay("14");
        assertThat(series.available()).isFalse();
        assertThat(series.source()).contains("Time Series");
        assertThat(series.value()).isNull();

        MetricValue<Map<String, Long>> dist = payments.getPaymentStatusDistribution();
        assertThat(dist.available()).isFalse();
        assertThat(dist.source()).contains("Status Distribution");
        assertThat(dist.value()).isNull();

        MetricValue<List<TransactionItem>> txns = payments.getRecentTransactions(10);
        assertThat(txns.available()).isFalse();
        assertThat(txns.source()).contains("Admin Global Feed");
        assertThat(txns.value()).isNull();
    }

    @Test
    @DisplayName("StubFinanceCommissionAdapter: commission is unavailable with WP07 source")
    void commissionStub() {
        StubFinanceCommissionAdapter commission = new StubFinanceCommissionAdapter();
        assertThat(commission.getCommissionEarnedMonth().available()).isFalse();
        assertThat(commission.getCommissionEarnedMonth().source()).contains("Commission Service");
        assertThat(commission.getCommissionEarnedMonth().value()).isNull();
    }

    @Test
    @DisplayName("StubFinanceRefundsAdapter: pending refunds are unavailable with WP07 source")
    void refundsStub() {
        StubFinanceRefundsAdapter refunds = new StubFinanceRefundsAdapter();
        assertThat(refunds.getPendingRefunds().available()).isFalse();
        assertThat(refunds.getPendingRefunds().source()).contains("Refund Service");
        assertThat(refunds.getPendingRefunds().value()).isNull();
    }
}
