package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceReportsPort;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutQueryService;

/**
 * Reports port implementation:
 * - "payout": Real query via {@link AdminPayoutQueryService}.
 * - "transaction": Stub (available=false, source="WP07 Payment Gateway Reporting").
 * - "category-performance": Stub (available=false, source="WP07 Category Financial Aggregation").
 */
@Component
public class Wp07ReportsAdapter implements FinanceReportsPort {

    private final AdminPayoutQueryService adminPayoutQueryService;
    private final CategoryDisplayPort categoryDisplayPort;

    public Wp07ReportsAdapter(AdminPayoutQueryService adminPayoutQueryService, CategoryDisplayPort categoryDisplayPort) {
        this.adminPayoutQueryService = Objects.requireNonNull(adminPayoutQueryService, "adminPayoutQueryService must not be null");
        this.categoryDisplayPort = Objects.requireNonNull(categoryDisplayPort, "categoryDisplayPort must not be null");
    }

    @Override
    public FinanceReportResponse getReport(String type, Instant from, Instant to, String category) {
        if ("payout".equalsIgnoreCase(type)) {
            return buildPayoutReport(from, to);
        } else if ("transaction".equalsIgnoreCase(type)) {
            return FinanceReportResponse.unavailable("transaction", "WP07 Payment Gateway Reporting");
        } else if ("category-performance".equalsIgnoreCase(type)) {
            return FinanceReportResponse.unavailable("category-performance", "WP07 Category Financial Aggregation");
        } else {
            return FinanceReportResponse.unavailable(type, "Unknown report type");
        }
    }

    private FinanceReportResponse buildPayoutReport(Instant from, Instant to) {
        // Query up to 5000 rows
        Page<Payout> page = adminPayoutQueryService.getPayouts(0, 5000, null, null, from, to);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (page != null && page.getContent() != null) {
            for (Payout p : page.getContent()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", p.getId());
                row.put("providerId", p.getProviderId());
                row.put("amount", p.getAmount() != null ? p.getAmount().toPlainString() : "0.00");
                row.put("currency", p.getCurrency() != null ? p.getCurrency() : "LKR");
                row.put("status", p.getStatus() != null ? p.getStatus().name() : PayoutStatus.PENDING.name());
                row.put("processedBy", p.getProcessedBy() != null ? p.getProcessedBy() : "");
                row.put("transferReference", p.getTransferReference() != null ? p.getTransferReference() : "");
                row.put("createdAt", p.getCreatedAt() != null ? p.getCreatedAt().toString() : "");
                rows.add(row);
            }
        }

        // Header metrics: Gross GMV, Commission, Refund Rate are NOT provided by WP07 for payouts.
        // TL rule: NO own financial calculations — return available: false.
        Map<String, MetricValue<Object>> headerMetrics = new LinkedHashMap<>();
        headerMetrics.put("grossGmv", MetricValue.unavailable("WP07 Payout Gross Calculation"));
        headerMetrics.put("commission", MetricValue.unavailable("WP07 Commission Calculation"));
        headerMetrics.put("refundRate", MetricValue.unavailable("WP07 Refund Rate Calculation"));

        long total = page != null ? page.getTotalElements() : 0;
        return new FinanceReportResponse(
                "payout",
                true,
                "WP07 AdminPayoutQueryService",
                headerMetrics,
                rows,
                total
        );
    }
}
