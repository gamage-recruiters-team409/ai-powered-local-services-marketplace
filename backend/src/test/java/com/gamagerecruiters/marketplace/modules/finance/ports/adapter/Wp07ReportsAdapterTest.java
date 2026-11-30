package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutQueryService;

class Wp07ReportsAdapterTest {

    private AdminPayoutQueryService queryService;
    private CategoryDisplayPort categoryPort;
    private Wp07ReportsAdapter adapter;

    @BeforeEach
    void setUp() {
        queryService = mock(AdminPayoutQueryService.class);
        categoryPort = mock(CategoryDisplayPort.class);
        adapter = new Wp07ReportsAdapter(queryService, categoryPort);
    }

    @Test
    @DisplayName("payout report is available with real data from WP07")
    void payoutReportAvailable() {
        Payout p = new Payout("rk-1", "prov-1", new BigDecimal("10000.00"), "LKR");
        when(queryService.getPayouts(anyInt(), anyInt(), isNull(), isNull(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(p), PageRequest.of(0, 100), 1));

        FinanceReportResponse report = adapter.getReport("payout", Instant.now().minusSeconds(86400), Instant.now(), null);

        assertThat(report.available()).isTrue();
        assertThat(report.reportType()).isEqualTo("payout");
        assertThat(report.source()).contains("AdminPayoutQueryService");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0).get("providerId")).isEqualTo("prov-1");
        assertThat(report.rows().get(0).get("amount")).isEqualTo("10000.00");
        assertThat(report.rows().get(0).get("status")).isEqualTo("PENDING");
        // Header metrics are unavailable — no own calculations
        assertThat(report.headerMetrics().get("grossGmv").available()).isFalse();
        assertThat(report.headerMetrics().get("commission").available()).isFalse();
        assertThat(report.headerMetrics().get("refundRate").available()).isFalse();
    }

    @Test
    @DisplayName("transaction report is unavailable — no WP07 facade")
    void transactionReportUnavailable() {
        FinanceReportResponse report = adapter.getReport("transaction", null, null, null);

        assertThat(report.available()).isFalse();
        assertThat(report.source()).isEqualTo("WP07 Payment Gateway Reporting");
        assertThat(report.rows()).isEmpty();
    }

    @Test
    @DisplayName("category-performance report is unavailable — no WP07 facade")
    void categoryPerformanceReportUnavailable() {
        FinanceReportResponse report = adapter.getReport("category-performance", null, null, null);

        assertThat(report.available()).isFalse();
        assertThat(report.source()).isEqualTo("WP07 Category Financial Aggregation");
        assertThat(report.rows()).isEmpty();
    }

    @Test
    @DisplayName("payout report with category filter throws 400 UNSUPPORTED_FILTER")
    void payoutReportRejectsCategoryFilter() {
        com.gamagerecruiters.marketplace.common.exception.ApiException ex =
                org.assertj.core.api.Assertions.catchThrowableOfType(
                        () -> adapter.getReport("payout", null, null, "cleaning"),
                        com.gamagerecruiters.marketplace.common.exception.ApiException.class
                );

        assertThat(ex).isNotNull();
        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("UNSUPPORTED_FILTER");
    }

    @Test
    @DisplayName("unknown report type returns unavailable")
    void unknownReportTypeUnavailable() {
        FinanceReportResponse report = adapter.getReport("xyz", null, null, null);

        assertThat(report.available()).isFalse();
        assertThat(report.source()).isEqualTo("Unknown report type");
    }
}
