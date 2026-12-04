package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.IOException;
import java.io.Writer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutSummaryResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService.CommissionSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CapturedFinancialSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.PendingRefundSummary;

/**
 * Read-only WP07 integration contract for administrative financial reporting.
 *
 * Delegates financial calculations to the authoritative reporting service
 * and exposes only the data required by consuming modules.
 *
 * Consuming controllers must enforce finance administrator authorization.
 */
@Service
public class FinancialReportingFacade {

    private static final ZoneId REPORTING_ZONE = ZoneId.of("Asia/Colombo");

    private final AdminFinancialReportingService reportingService;
    private final AdminTransactionReportService transactionReportService;
    private final AdminCommissionReportingService commissionReportingService;
    private final AdminPayoutQueryService payoutQueryService;
    private final AdminPayoutReportService payoutReportService;
    private final AdminReconciliationExportService reconciliationExportService;
    private final Clock clock;

    @Autowired
    public FinancialReportingFacade(
            AdminFinancialReportingService reportingService,
            AdminTransactionReportService transactionReportService,
            AdminCommissionReportingService commissionReportingService,
            AdminPayoutQueryService payoutQueryService,
            AdminPayoutReportService payoutReportService,
            AdminReconciliationExportService reconciliationExportService) {

        this(reportingService, transactionReportService,
                commissionReportingService, payoutQueryService,
                payoutReportService, reconciliationExportService,
                Clock.systemUTC());
    }

    /**
     * Allows deterministic reporting date calculations in tests.
     */
    FinancialReportingFacade(
            AdminFinancialReportingService reportingService,
            AdminTransactionReportService transactionReportService,
            AdminCommissionReportingService commissionReportingService,
            AdminPayoutQueryService payoutQueryService,
            AdminPayoutReportService payoutReportService,
            AdminReconciliationExportService reconciliationExportService,
            Clock clock) {

        this.reportingService = Objects.requireNonNull(
                reportingService, "Reporting service is required");

        this.transactionReportService = Objects.requireNonNull(
                transactionReportService, "Transaction report service is required");

        this.commissionReportingService = Objects.requireNonNull(
                commissionReportingService, "Commission reporting service is required");

        this.payoutQueryService = Objects.requireNonNull(
                payoutQueryService, "Payout query service is required");

        this.payoutReportService = Objects.requireNonNull(
                payoutReportService, "Payout report service is required");

        this.reconciliationExportService = Objects.requireNonNull(
                reconciliationExportService, "Reconciliation export service is required");

        this.clock = Objects.requireNonNull(
                clock, "Clock is required");
    }

    /**
     * Returns successfully captured payment count and gross volume
     * for the current Sri Lankan calendar day.
     */
    public GrossPaymentSummary getPaymentsToday() {

        LocalDate today = LocalDate.now(
                clock.withZone(REPORTING_ZONE));

        Instant from = today
                .atStartOfDay(REPORTING_ZONE)
                .toInstant();

        Instant to = today.plusDays(1)
                .atStartOfDay(REPORTING_ZONE)
                .toInstant();

        return reportingService.getGrossPaymentSummary(from, to);
    }

    /**
     * Returns daily captured payment summaries for the requested
     * rolling reporting window, including the current calendar day.
     *
     * Supported windows: 7d, 14d, 30d and 90d.
     */
    public Map<LocalDate, GrossPaymentSummary> getPaymentsPerDay(
            String window) {

        if (window == null) {
            throw new IllegalArgumentException(
                    "Reporting window is required");
        }

        int days = switch (window) {
            case "7d" -> 7;
            case "14d" -> 14;
            case "30d" -> 30;
            case "90d" -> 90;
            default -> throw new IllegalArgumentException(
                    "Reporting window must be 7d, 14d, 30d or 90d");
        };

        LocalDate today = LocalDate.now(
                clock.withZone(REPORTING_ZONE));

        LocalDate to = today.plusDays(1);
        LocalDate from = to.minusDays(days);

        return reportingService.getDailyPaymentSummaries(
                from, to, REPORTING_ZONE);
    }

    /**
     * Returns gross captured payment totals for an explicit
     * inclusive-start, exclusive-end reporting interval.
     */
    public GrossPaymentSummary getGrossPaymentSummary(
            Instant from,
            Instant to) {

        return reportingService.getGrossPaymentSummary(from, to);
    }

    /**
     * Returns gross payment value, cumulative successful refunds,
     * net payment value and original captured commission for the
     * same verified LKR payment capture cohort.
     *
     * The interval is inclusive of the start and exclusive of the end.
     * Captured commission is not refund-adjusted recognized commission
     * or settled-period revenue.
     *
     * Callers must enforce administrative authorization.
     */
    public CapturedFinancialSummary getCapturedFinancialSummary(
            Instant from,
            Instant to) {

        return reportingService.getCapturedFinancialSummary(from, to);
    }

    /**
     * Returns counts grouped by authoritative WP07 payment statuses.
     *
     * Finance-specific presentation categories are not inferred here.
     */
    public Map<String, Long> getPaymentStatusDistribution() {

        return reportingService.getPaymentStatusDistribution();
    }

    /**
     * Returns the count and monetary amount of unresolved
     * refund operations.
     */
    public PendingRefundSummary getPendingRefunds() {

        return reportingService.getPendingRefundSummary();
    }

    /**
     * Returns recent payment records as safe, immutable DTOs.
     *
     * Gateway references and internal reservation information
     * are deliberately excluded.
     */
    public List<AdminTransactionResponse> getRecentTransactions(
            int limit) {

        return reportingService.getRecentPaymentRecords(limit)
                .stream()
                .map(payment -> new AdminTransactionResponse(
                        payment.getId(),
                        payment.getBookingId(),
                        payment.getAmount(),
                        payment.getCurrency(),
                        payment.getStatus(),
                        payment.getCreatedAt()))
                .toList();
    }

    /**
     * Returns current retained commission for payments whose earnings
     * were recognized within the requested reporting interval.
     *
     * This is a recognition-cohort metric, not a settled-period
     * accounting journal.
     */
    public CommissionSummary getRecognizedCommission(
            Instant from,
            Instant to) {

        return commissionReportingService.getRecognizedCommission(from, to);
    }

    /**
     * Returns current retained commission for earnings recognized
     * from the start of the current Sri Lankan calendar month
     * through the reporting instant.
     *
     * This is a recognition-cohort metric, not settled-period revenue.
     */
    public CommissionSummary getMonthToDateRecognizedCommission() {

        Instant to = clock.instant();

        Instant from = to.atZone(REPORTING_ZONE)
                .toLocalDate()
                .withDayOfMonth(1)
                .atStartOfDay(REPORTING_ZONE)
                .toInstant();

        if (from.equals(to)) {
            return new CommissionSummary(
                    0L, java.math.BigDecimal.ZERO.setScale(2), "LKR");
        }

        return commissionReportingService.getRecognizedCommission(from, to);
    }

    /**
     * Streams transaction report rows as CSV for the requested interval.
     *
     * Consuming controllers must enforce finance administrator authorization.
     * The caller owns the supplied writer.
     */
    public void exportTransactionReportCsv(
            Instant from,
            Instant to,
            Writer writer) throws IOException {

        transactionReportService.exportCsv(from, to, writer);
    }

    /**
     * Returns a paginated transaction report for the requested interval.
     */
    public AdminTransactionReportResponse getTransactionReport(
            Instant from,
            Instant to,
            int page,
            int size) {

        return transactionReportService.getReport(from, to, page, size);
    }

    /**
     * Returns gross captured payment counts and volumes grouped by
     * historical service category for the requested reporting interval.
     *
     * A null category ID in a summary represents payments without
     * a verified historical category snapshot.
     *
     * The interval is inclusive of from and exclusive of to.
     * Callers must enforce finance administrator authorization.
     */
    public List<AdminFinancialReportingService.CategoryGrossPaymentSummary>
            getCategoryGrossPaymentSummaries(
                    Instant from,
                    Instant to) {

        return reportingService.getCategoryGrossPaymentSummaries(
                from, to);
    }

    /**
     * Returns a paginated transaction report filtered by historical
     * service category.
     *
     * A null category ID includes all categories and legacy payments.
     * Callers must enforce finance administrator authorization.
     */
    public AdminTransactionReportResponse getTransactionReport(
            Instant from,
            Instant to,
            int page,
            int size,
            String categoryId) {

        return transactionReportService.getReport(
                from, to, page, size, categoryId);
    }

    /**
     * Streams a transaction CSV report filtered by historical
     * service category.
     *
     * A null category ID includes all categories and legacy payments.
     * The caller retains ownership of the supplied writer.
     * Callers must enforce finance administrator authorization.
     */
    public void exportTransactionReportCsv(
            Instant from,
            Instant to,
            String categoryId,
            Writer writer) throws IOException {

        transactionReportService.exportCsv(
                from, to, categoryId, writer);
    }


    /**
     * Returns financial performance grouped by historical service
     * category for the requested payment capture interval.
     *
     * The interval is inclusive of from and exclusive of to.
     *
     * Refund totals represent cumulative successful refunds against
     * the captured payment cohort. Captured commission represents
     * the original commission snapshot, not retained commission.
     *
     * A null category ID identifies legacy payments without a
     * historical category snapshot.
     *
     * Callers must enforce finance administrator authorization.
     */
    public List<AdminFinancialReportingService.CategoryFinancialPerformanceSummary>
            getCategoryFinancialPerformanceSummaries(
                    Instant from,
                    Instant to) {

        return reportingService
                .getCategoryFinancialPerformanceSummaries(from, to);
    }

    /**
     * Returns global payout counts grouped by persisted lifecycle status.
     */
    public PayoutSummaryResponse getPayoutSummary() {

        return payoutQueryService.getSummary();
    }

    /**
     * Returns a paginated report of payout requests created within
     * the inclusive-start, exclusive-end reporting interval.
     *
     * Callers must enforce finance administrator authorization.
     */
    public AdminPayoutReportResponse getPayoutReport(
            Instant from,
            Instant to,
            int page,
            int size) {

        return AdminPayoutReportResponse.from(
                payoutReportService.getReport(from, to, page, size));
    }

    /**
     * Streams payout request records using the same reporting interval
     * and currency criteria as the paginated payout report.
     *
     * Record and character limits are enforced by the export service.
     * Callers must enforce finance administrator authorization,
     * retain ownership of the writer and discard incomplete output
     * if the export fails.
     */
    public void exportPayoutReportCsv(
            Instant from,
            Instant to,
            Writer writer) throws IOException {

        reconciliationExportService.exportPayoutCsv(from, to, writer);
    }

}
