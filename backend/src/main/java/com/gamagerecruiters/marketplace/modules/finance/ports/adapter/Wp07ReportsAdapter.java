package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinanceReportsPort;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CategoryFinancialPerformanceSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutQueryService;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

/**
 * Reports port implementation:
 * - "payout": Real query via {@link AdminPayoutQueryService}.
 * - "transaction": Real query via {@link FinancialReportingFacade#getTransactionReport}.
 * - "category-performance": Real query via {@link FinancialReportingFacade#getCategoryFinancialPerformanceSummaries}.
 */
@Component
public class Wp07ReportsAdapter implements FinanceReportsPort {

    private static final Logger log = LoggerFactory.getLogger(Wp07ReportsAdapter.class);
    private static final String WP07_FACADE_SOURCE = "WP07 FinancialReportingFacade";

    private final AdminPayoutQueryService adminPayoutQueryService;
    private final CategoryDisplayPort categoryDisplayPort;
    private final Optional<FinancialReportingFacade> financialReportingFacade;

    @Autowired
    public Wp07ReportsAdapter(AdminPayoutQueryService adminPayoutQueryService,
                              CategoryDisplayPort categoryDisplayPort,
                              Optional<FinancialReportingFacade> financialReportingFacade) {
        this.adminPayoutQueryService = Objects.requireNonNull(adminPayoutQueryService, "adminPayoutQueryService must not be null");
        this.categoryDisplayPort = Objects.requireNonNull(categoryDisplayPort, "categoryDisplayPort must not be null");
        this.financialReportingFacade = financialReportingFacade != null ? financialReportingFacade : Optional.empty();
    }

    public Wp07ReportsAdapter(AdminPayoutQueryService adminPayoutQueryService, CategoryDisplayPort categoryDisplayPort) {
        this(adminPayoutQueryService, categoryDisplayPort, Optional.empty());
    }

    @Override
    public FinanceReportResponse getReport(String type, Instant from, Instant to, String category) {
        if ("payout".equalsIgnoreCase(type)) {
            if (category != null && !category.isBlank() && !"all".equalsIgnoreCase(category.trim())) {
                throw new com.gamagerecruiters.marketplace.common.exception.ApiException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        "UNSUPPORTED_FILTER",
                        "Category filtering is not supported for payout reports"
                );
            }
            return buildPayoutReport(from, to);
        } else if ("transaction".equalsIgnoreCase(type)) {
            if (financialReportingFacade.isEmpty()) {
                return FinanceReportResponse.unavailable("transaction", "WP07 Payment Gateway Reporting");
            }
            return buildTransactionReport(from, to);
        } else if ("category-performance".equalsIgnoreCase(type)) {
            if (financialReportingFacade.isEmpty()) {
                return FinanceReportResponse.unavailable("category-performance", "WP07 Category Financial Aggregation");
            }
            return buildCategoryPerformanceReport(from, to, category);
        } else {
            return FinanceReportResponse.unavailable(type, "Unknown report type");
        }
    }

    private static final int BATCH_SIZE = 100;
    private static final int MAX_EXPORT_LIMIT = 5000;

    private FinanceReportResponse buildPayoutReport(Instant from, Instant to) {
        List<Map<String, Object>> rows = new ArrayList<>();
        long totalElements = 0;
        int pageIndex = 0;

        while (rows.size() < MAX_EXPORT_LIMIT) {
            Page<Payout> page = adminPayoutQueryService.getPayouts(pageIndex, BATCH_SIZE, null, null, from, to);
            if (page == null || page.getContent() == null || page.getContent().isEmpty()) {
                break;
            }
            totalElements = page.getTotalElements();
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
                if (rows.size() >= MAX_EXPORT_LIMIT) {
                    break;
                }
            }
            if (page.isLast()) {
                break;
            }
            pageIndex++;
        }

        // Header metrics: Gross GMV, Commission, Refund Rate are NOT provided by WP07 for payouts.
        // TL rule: NO own financial calculations — return available: false.
        Map<String, MetricValue<Object>> headerMetrics = new LinkedHashMap<>();
        headerMetrics.put("grossGmv", MetricValue.unavailable("WP07 Payout Gross Calculation"));
        headerMetrics.put("commission", MetricValue.unavailable("WP07 Commission Calculation"));
        headerMetrics.put("refundRate", MetricValue.unavailable("WP07 Refund Rate Calculation"));

        return new FinanceReportResponse(
                "payout",
                true,
                "WP07 AdminPayoutQueryService",
                headerMetrics,
                rows,
                totalElements
        );
    }

    private FinanceReportResponse buildTransactionReport(Instant from, Instant to) {
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(Duration.ofDays(30));
        if (!effectiveFrom.isBefore(effectiveTo)) {
            effectiveFrom = effectiveTo.minus(Duration.ofDays(1));
        }

        AdminTransactionReportResponse report = null;
        try {
            report = financialReportingFacade.get()
                    .getTransactionReport(effectiveFrom, effectiveTo, 0, BATCH_SIZE);
        } catch (RuntimeException ex) {
            log.warn("event=FINANCE_TRANSACTION_REPORT_FAILED cause={} — falling back to recent transactions",
                    ex.getMessage());
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        if (report != null && report.rows() != null) {
            for (AdminTransactionReportRow r : report.rows()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("transactionId", r.transactionId());
                row.put("bookingId", r.bookingId());
                row.put("grossAmount", r.grossAmount() != null ? r.grossAmount().toPlainString() : "0.00");
                row.put("refundedAmount", r.refundedAmount() != null ? r.refundedAmount().toPlainString() : "0.00");
                row.put("platformCommissionFee", r.platformCommissionFee() != null ? r.platformCommissionFee().toPlainString() : "0.00");
                row.put("currency", r.currency() != null ? r.currency() : "LKR");
                row.put("paymentMethod", r.paymentMethod() != null ? r.paymentMethod() : "—");
                row.put("status", r.status() != null ? r.status().name() : "");
                row.put("createdAt", r.createdAt() != null ? r.createdAt().toString() : "");
                rows.add(row);
            }
        } else if (report == null) {
            try {
                for (var tx : financialReportingFacade.get().getRecentTransactions(BATCH_SIZE)) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("transactionId", tx.transactionId());
                    row.put("bookingId", tx.bookingId());
                    row.put("grossAmount", tx.amount() != null ? tx.amount().toPlainString() : "0.00");
                    row.put("currency", tx.currency() != null ? tx.currency() : "LKR");
                    row.put("status", tx.status() != null ? tx.status().name() : "");
                    row.put("createdAt", tx.timestamp() != null ? tx.timestamp().toString() : "");
                    rows.add(row);
                }
            } catch (RuntimeException ignored) { }
        }

        AdminTransactionReportSummary summary = report != null ? report.summary() : null;
        Map<String, MetricValue<Object>> headerMetrics = new LinkedHashMap<>();
        if (summary != null) {
            BigDecimal gross = summary.grossVolume() != null ? summary.grossVolume() : BigDecimal.ZERO;
            BigDecimal refunds = summary.refundVolume() != null ? summary.refundVolume() : BigDecimal.ZERO;
            BigDecimal commission = summary.totalPlatformCommissionCaptured() != null
                    ? summary.totalPlatformCommissionCaptured() : BigDecimal.ZERO;
            BigDecimal refundPct = gross.compareTo(BigDecimal.ZERO) > 0
                    ? refunds.multiply(BigDecimal.valueOf(100)).divide(gross, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            headerMetrics.put("grossGmv", MetricValue.of(gross, WP07_FACADE_SOURCE));
            headerMetrics.put("commission", MetricValue.of(commission, WP07_FACADE_SOURCE));
            headerMetrics.put("refundRate", MetricValue.of(refundPct, WP07_FACADE_SOURCE));
        } else {
            try {
                var grossSummary = financialReportingFacade.get().getGrossPaymentSummary(effectiveFrom, effectiveTo);
                if (grossSummary != null && grossSummary.volume() != null) {
                    headerMetrics.put("grossGmv", MetricValue.of(grossSummary.volume(), WP07_FACADE_SOURCE));
                }
            } catch (RuntimeException ignored) { }
        }

        long totalRows = report != null ? report.totalElements() : rows.size();
        return new FinanceReportResponse("transaction", true, WP07_FACADE_SOURCE, headerMetrics, rows, totalRows);
    }

    private FinanceReportResponse buildCategoryPerformanceReport(Instant from, Instant to, String categoryFilter) {
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(Duration.ofDays(30));
        if (!effectiveFrom.isBefore(effectiveTo)) {
            effectiveFrom = effectiveTo.minus(Duration.ofDays(1));
        }

        List<CategoryFinancialPerformanceSummary> summaries;
        try {
            summaries = financialReportingFacade.get()
                    .getCategoryFinancialPerformanceSummaries(effectiveFrom, effectiveTo);
        } catch (RuntimeException ex) {
            log.warn("event=FINANCE_CATEGORY_REPORT_FAILED cause={}", ex.getMessage());
            summaries = List.of();
        }

        Map<String, String> categoryNames = categoryDisplayPort.getCategoryNames();
        String filter = (categoryFilter != null && !categoryFilter.isBlank()
                && !"all".equalsIgnoreCase(categoryFilter.trim()))
                ? categoryFilter.trim().toLowerCase()
                : null;

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalRefunds = BigDecimal.ZERO;
        BigDecimal totalCommission = BigDecimal.ZERO;

        for (CategoryFinancialPerformanceSummary s : summaries) {
            String catId = s.categoryId() != null ? s.categoryId() : "uncategorized";
            String catName = s.categoryId() != null
                    ? categoryNames.getOrDefault(s.categoryId(), s.categoryId())
                    : "Uncategorized";
            if (filter != null && !catId.toLowerCase().contains(filter) && !catName.toLowerCase().contains(filter)) {
                continue;
            }
            BigDecimal gross = s.grossVolume() != null ? s.grossVolume() : BigDecimal.ZERO;
            BigDecimal refund = s.refundVolume() != null ? s.refundVolume() : BigDecimal.ZERO;
            BigDecimal net = s.netVolume() != null ? s.netVolume() : BigDecimal.ZERO;
            BigDecimal commission = s.capturedCommission() != null ? s.capturedCommission() : BigDecimal.ZERO;

            totalGross = totalGross.add(gross);
            totalRefunds = totalRefunds.add(refund);
            totalCommission = totalCommission.add(commission);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("categoryId", catId);
            row.put("categoryName", catName);
            row.put("capturedPayments", s.capturedPaymentCount());
            row.put("grossVolume", gross.toPlainString());
            row.put("refundedPayments", s.refundedPaymentCount());
            row.put("refundVolume", refund.toPlainString());
            row.put("netVolume", net.toPlainString());
            row.put("capturedCommission", commission.toPlainString());
            row.put("currency", s.currency() != null ? s.currency() : "LKR");
            rows.add(row);
        }

        BigDecimal refundPct = totalGross.compareTo(BigDecimal.ZERO) > 0
                ? totalRefunds.multiply(BigDecimal.valueOf(100)).divide(totalGross, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        Map<String, MetricValue<Object>> headerMetrics = new LinkedHashMap<>();
        headerMetrics.put("grossGmv", MetricValue.of(totalGross, WP07_FACADE_SOURCE));
        headerMetrics.put("commission", MetricValue.of(totalCommission, WP07_FACADE_SOURCE));
        headerMetrics.put("refundRate", MetricValue.of(refundPct, WP07_FACADE_SOURCE));

        return new FinanceReportResponse("category-performance", true, WP07_FACADE_SOURCE,
                headerMetrics, rows, rows.size());
    }
}
