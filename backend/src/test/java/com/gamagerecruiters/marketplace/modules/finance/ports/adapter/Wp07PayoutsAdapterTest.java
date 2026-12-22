package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PayoutMetric;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutSummaryResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutQueryService;

class Wp07PayoutsAdapterTest {

    private AdminPayoutQueryService queryService;
    private Wp07PayoutsAdapter adapter;

    @BeforeEach
    void setUp() {
        queryService = mock(AdminPayoutQueryService.class);
        adapter = new Wp07PayoutsAdapter(queryService);
    }

    @Test
    @DisplayName("getPayoutsSummary returns real counts from WP07, marks nextCycle and vendorPartners unavailable")
    void summaryReturnsRealCounts() {
        when(queryService.getSummary()).thenReturn(new PayoutSummaryResponse(5, 2, 10, 1));

        MetricValue<PayoutMetric> result = adapter.getPayoutsSummary();

        assertThat(result.available()).isTrue();
        assertThat(result.source()).isEqualTo("WP07 AdminPayoutQueryService");
        assertThat(result.value().pendingCount()).isEqualTo(5);
        assertThat(result.value().processingCount()).isEqualTo(2);
        assertThat(result.value().paidCount()).isEqualTo(10);
        assertThat(result.value().failedCount()).isEqualTo(1);
        assertThat(result.value().nextCycleAvailable()).isFalse();
        assertThat(result.value().vendorPartnersAvailable()).isFalse();
        assertThat(result.value().nextCycle()).isNull();
        assertThat(result.value().vendorPartnersCount()).isNull();
    }
}
