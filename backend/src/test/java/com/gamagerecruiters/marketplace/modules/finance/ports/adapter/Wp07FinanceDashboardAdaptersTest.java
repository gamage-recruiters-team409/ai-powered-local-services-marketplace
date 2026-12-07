package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService.CommissionSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.PendingRefundSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

class Wp07FinanceDashboardAdaptersTest {

    private final FinancialReportingFacade facade = mock(FinancialReportingFacade.class);
    private final Wp07PaymentsAdapter paymentsAdapter = new Wp07PaymentsAdapter(facade);
    private final Wp07CommissionAdapter commissionAdapter = new Wp07CommissionAdapter(facade);
    private final Wp07RefundsAdapter refundsAdapter = new Wp07RefundsAdapter(facade);

    @Test
    void wiresDashboardMetricsFromWp07Facade() {
        when(facade.getPaymentsToday()).thenReturn(new GrossPaymentSummary(3L, new BigDecimal("482000.00"), "LKR"));
        when(facade.getMonthToDateRecognizedCommission()).thenReturn(new CommissionSummary(10L, new BigDecimal("124000.00"), "LKR"));
        when(facade.getPendingRefunds()).thenReturn(new PendingRefundSummary(6L, new BigDecimal("84500.00"), "LKR"));
        when(facade.getPaymentsPerDay("90d")).thenReturn(Map.of(
                LocalDate.of(2026, 12, 4), new GrossPaymentSummary(2L, new BigDecimal("10000"), "LKR"),
                LocalDate.of(2026, 12, 5), new GrossPaymentSummary(1L, new BigDecimal("20000"), "LKR")));
        when(facade.getPaymentStatusDistribution()).thenReturn(Map.of(
                "CAPTURED", 7L,
                "INITIATED", 2L,
                "REFUNDED", 1L,
                "FAILED", 1L));
        when(facade.getRecentTransactions(10)).thenReturn(List.of(
                new AdminTransactionResponse("tx-1234567890", "bk-99990001", new BigDecimal("45000"), "LKR",
                        PaymentStatus.CAPTURED, Instant.parse("2026-12-05T06:00:00Z"))));

        var today = paymentsAdapter.getPaymentsToday();
        assertThat(today.available()).isTrue();
        assertThat(today.value()).isEqualTo(new BigDecimal("482000.00"));

        var comm = commissionAdapter.getCommissionEarnedMonth();
        assertThat(comm.available()).isTrue();
        assertThat(comm.value()).isEqualTo(new BigDecimal("124000.00"));

        var refunds = refundsAdapter.getPendingRefunds();
        assertThat(refunds.available()).isTrue();
        assertThat(refunds.value()).isEqualTo(6L);

        var perDay = paymentsAdapter.getPaymentsPerDay("quarter");
        assertThat(perDay.available()).isTrue();
        assertThat(perDay.value()).hasSize(2);
        assertThat(perDay.value().get(0).date()).isEqualTo("2026-12-04");

        var dist = paymentsAdapter.getPaymentStatusDistribution();
        assertThat(dist.available()).isTrue();
        assertThat(dist.value()).containsEntry("PAID", 7L).containsEntry("PENDING", 2L)
                .containsEntry("REFUNDED", 1L).containsEntry("FAILED", 1L);

        var txs = paymentsAdapter.getRecentTransactions(10);
        assertThat(txs.available()).isTrue();
        assertThat(txs.value()).hasSize(1);
        assertThat(txs.value().get(0).status()).isEqualTo("Paid");
    }
}
