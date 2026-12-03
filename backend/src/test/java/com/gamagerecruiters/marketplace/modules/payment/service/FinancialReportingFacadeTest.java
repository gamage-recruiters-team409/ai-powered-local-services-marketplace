package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutSummaryResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService.CommissionSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CategoryFinancialPerformanceSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CategoryGrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.PendingRefundSummary;

/**
 * Verifies the WP07 financial reporting integration contract.
 */
class FinancialReportingFacadeTest {

    private static final ZoneId COLOMBO = ZoneId.of("Asia/Colombo");

    private static final Instant NOW = Instant.parse("2026-11-30T20:00:00Z");

    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private AdminFinancialReportingService reportingService;
    private AdminTransactionReportService transactionReportService;
    private AdminCommissionReportingService commissionReportingService;
    private AdminPayoutQueryService payoutQueryService;
    private AdminPayoutReportService payoutReportService;
    private AdminReconciliationExportService reconciliationExportService;
    private FinancialReportingFacade facade;

    @BeforeEach
    void setUp() {

        reportingService = mock(
                AdminFinancialReportingService.class);

        transactionReportService = mock(
                AdminTransactionReportService.class);

        commissionReportingService = mock(
                AdminCommissionReportingService.class);

        payoutQueryService = mock(AdminPayoutQueryService.class);
        payoutReportService = mock(AdminPayoutReportService.class);
        reconciliationExportService = mock(AdminReconciliationExportService.class);

        facade = new FinancialReportingFacade(
                reportingService, transactionReportService,
                commissionReportingService, payoutQueryService,
                payoutReportService, reconciliationExportService,
                FIXED_CLOCK);
    }

    @Test
    void paymentsTodayUsesSriLankanCalendarDay() {

        Instant from = Instant.parse("2026-11-30T18:30:00Z");

        Instant to = Instant.parse("2026-12-01T18:30:00Z");

        GrossPaymentSummary expected = new GrossPaymentSummary(
                3L, money("4500.00"), "LKR");

        when(reportingService.getGrossPaymentSummary(from, to))
                .thenReturn(expected);

        assertEquals(expected, facade.getPaymentsToday());

        verify(reportingService)
                .getGrossPaymentSummary(from, to);
    }

    @Test
    void sevenDayWindowIncludesCurrentCalendarDay() {

        assertReportingWindow("7d", 7);
    }

    @Test
    void fourteenDayWindowIncludesCurrentCalendarDay() {

        assertReportingWindow("14d", 14);
    }

    @Test
    void thirtyDayWindowIncludesCurrentCalendarDay() {

        assertReportingWindow("30d", 30);
    }

    @Test
    void ninetyDayWindowIncludesCurrentCalendarDay() {

        assertReportingWindow("90d", 90);
    }

    @Test
    void rejectsUnsupportedReportingWindows() {

        for (String window : List.of(
                "", "15d", "quarter", "365d", "invalid")) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> facade.getPaymentsPerDay(window));
        }

        verifyNoInteractions(reportingService);
    }

    @Test
    void rejectsNullReportingWindow() {

        assertThrows(
                IllegalArgumentException.class,
                () -> facade.getPaymentsPerDay(null));

        verifyNoInteractions(reportingService);
    }

    @Test
    void customGrossSummaryDelegatesWithoutChangingBoundaries() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");

        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        GrossPaymentSummary expected = new GrossPaymentSummary(
                12L, money("25000.50"), "LKR");

        when(reportingService.getGrossPaymentSummary(from, to))
                .thenReturn(expected);

        assertEquals(
                expected,
                facade.getGrossPaymentSummary(from, to));

        verify(reportingService)
                .getGrossPaymentSummary(from, to);
    }

    @Test
    void statusDistributionPreservesAuthoritativeStatuses() {

        Map<String, Long> expected = Map.of(
                "CAPTURED", 10L,
                "PARTIALLY_REFUNDED", 2L,
                "REFUND_PENDING", 3L,
                "FAILED", 1L);

        when(reportingService.getPaymentStatusDistribution())
                .thenReturn(expected);

        assertEquals(
                expected,
                facade.getPaymentStatusDistribution());

        verify(reportingService)
                .getPaymentStatusDistribution();
    }

    @Test
    void pendingRefundSummaryDelegatesWithoutRecalculation() {

        PendingRefundSummary expected = new PendingRefundSummary(
                4L, money("3500.25"), "LKR");

        when(reportingService.getPendingRefundSummary())
                .thenReturn(expected);

        assertEquals(expected, facade.getPendingRefunds());

        verify(reportingService).getPendingRefundSummary();
    }

    @Test
    void recentTransactionsMapOnlyReportingFields() {

        Payment payment = seedPayment(
                "payment-001",
                PaymentStatus.CAPTURED,
                "1250.75");

        payment.setGatewayRef("internal-gateway-reference");
        payment.setGatewayPaymentIntentId("internal-intent");
        payment.setCheckoutReservationToken("checkout-token");
        payment.setRefundReservationToken("refund-token");

        when(reportingService.getRecentPaymentRecords(10))
                .thenReturn(List.of(payment));

        AdminTransactionResponse expected = new AdminTransactionResponse(
                "payment-001",
                "booking-payment-001",
                money("1250.75"),
                "LKR",
                PaymentStatus.CAPTURED,
                NOW);

        assertEquals(
                List.of(expected),
                facade.getRecentTransactions(10));

        verify(reportingService).getRecentPaymentRecords(10);
    }

    @Test
    void recentTransactionsPreserveQueryOrdering() {

        Payment first = seedPayment(
                "payment-b",
                PaymentStatus.CAPTURED,
                "200.00");

        Payment second = seedPayment(
                "payment-a",
                PaymentStatus.INITIATED,
                "100.00");

        when(reportingService.getRecentPaymentRecords(2))
                .thenReturn(List.of(first, second));

        var result = facade.getRecentTransactions(2);

        assertEquals(
                List.of("payment-b", "payment-a"),
                result.stream()
                        .map(AdminTransactionResponse::transactionId)
                        .toList());
    }

    @Test
    void recentTransactionsReturnEmptyListWhenNoRecordsExist() {

        when(reportingService.getRecentPaymentRecords(10))
                .thenReturn(List.of());

        assertTrue(
                facade.getRecentTransactions(10).isEmpty());
    }

    @Test
    void recentTransactionListIsImmutable() {

        Payment payment = seedPayment(
                "payment-001",
                PaymentStatus.CAPTURED,
                "100.00");

        when(reportingService.getRecentPaymentRecords(10))
                .thenReturn(List.of(payment));

        var result = facade.getRecentTransactions(10);

        assertThrows(
                UnsupportedOperationException.class,
                result::clear);
    }

    @Test
    void recentTransactionsPreserveOriginalAmountAfterRefund() {

        Payment payment = seedPayment(
                "payment-001",
                PaymentStatus.PARTIALLY_REFUNDED,
                "1000.00");

        payment.setRefundedAmount(money("250.00"));

        when(reportingService.getRecentPaymentRecords(10))
                .thenReturn(List.of(payment));

        AdminTransactionResponse result = facade.getRecentTransactions(10).get(0);

        assertEquals(money("1000.00"), result.amount());

        assertEquals(
                PaymentStatus.PARTIALLY_REFUNDED,
                result.status());
    }

    @Test
    void invalidTransactionLimitIsNotSilentlyIgnored() {

        when(reportingService.getRecentPaymentRecords(0))
                .thenThrow(new IllegalArgumentException(
                        "Invalid transaction limit"));

        assertThrows(
                IllegalArgumentException.class,
                () -> facade.getRecentTransactions(0));

        verify(reportingService).getRecentPaymentRecords(0);
    }

    @Test
    void reportingFailureIsNotConvertedIntoFalseZeroSummary() {

        when(reportingService.getPendingRefundSummary())
                .thenThrow(new IllegalStateException(
                        "Reporting unavailable"));

        assertThrows(
                IllegalStateException.class,
                facade::getPendingRefunds);
    }

    @Test
    void constructorRejectsMissingReportingService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        null, transactionReportService, commissionReportingService, payoutQueryService, payoutReportService, reconciliationExportService, FIXED_CLOCK));
    }

    @Test
    void constructorRejectsMissingClock() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService, transactionReportService, commissionReportingService, payoutQueryService, payoutReportService, reconciliationExportService, null));
    }

    @Test
    void constructorRejectsMissingTransactionReportService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService, null, commissionReportingService, payoutQueryService, payoutReportService, reconciliationExportService, FIXED_CLOCK));
    }

    @Test
    void csvExportDelegatesWithoutChangingArguments()
            throws IOException {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        facade.exportTransactionReportCsv(from, to, writer);

        verify(transactionReportService)
                .exportCsv(from, to, writer);

        verifyNoMoreInteractions(transactionReportService);

        verifyNoInteractions(
                reportingService, commissionReportingService);
    }

    @Test
    void csvExportPropagatesWriterFailure() throws IOException {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        IOException expected = new IOException(
                "CSV writer unavailable");

        doThrow(expected)
                .when(transactionReportService)
                .exportCsv(from, to, writer);

        IOException actual = assertThrows(
                IOException.class,
                () -> facade.exportTransactionReportCsv(
                        from, to, writer));

        assertSame(expected, actual);
    }

    @Test
    void csvExportPropagatesInvalidDateRange()
            throws IOException {

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        IllegalArgumentException expected =
                new IllegalArgumentException(
                        "Invalid reporting interval");

        doThrow(expected)
                .when(transactionReportService)
                .exportCsv(from, to, writer);

        IllegalArgumentException actual = assertThrows(
                IllegalArgumentException.class,
                () -> facade.exportTransactionReportCsv(
                        from, to, writer));

        assertSame(expected, actual);
    }

    @Test
    void transactionReportDelegatesWithoutChangingArguments() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        AdminTransactionReportResponse expected =
                mock(AdminTransactionReportResponse.class);

        when(transactionReportService.getReport(from, to, 2, 20))
                .thenReturn(expected);

        assertSame(expected,
                facade.getTransactionReport(from, to, 2, 20));

        verify(transactionReportService)
                .getReport(from, to, 2, 20);

        verifyNoInteractions(reportingService);
    }

    @Test
    void transactionReportPropagatesReportingFailure() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        when(transactionReportService.getReport(from, to, 0, 10))
                .thenThrow(new IllegalStateException(
                        "Transaction reporting unavailable"));

        assertThrows(
                IllegalStateException.class,
                () -> facade.getTransactionReport(from, to, 0, 10));
    }

    @Test
    void constructorRejectsMissingCommissionReportingService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService,
                        transactionReportService,
                        null,
                        payoutQueryService,
                        payoutReportService,
                        reconciliationExportService,
                        FIXED_CLOCK));
    }

    @Test
    void recognizedCommissionDelegatesWithoutRecalculation() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        CommissionSummary expected = new CommissionSummary(
                12L, money("2500.75"), "LKR");

        when(commissionReportingService.getRecognizedCommission(from, to))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getRecognizedCommission(from, to));

        verify(commissionReportingService)
                .getRecognizedCommission(from, to);

        verifyNoInteractions(
                reportingService, transactionReportService);
    }

    @Test
    void recognizedCommissionPropagatesReportingFailure() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        when(commissionReportingService.getRecognizedCommission(from, to))
                .thenThrow(new IllegalStateException(
                        "Commission reporting unavailable"));

        assertThrows(
                IllegalStateException.class,
                () -> facade.getRecognizedCommission(from, to));
    }

    @Test
    void monthToDateCommissionUsesSriLankanMonthBoundary() {

        Instant from = Instant.parse("2026-11-30T18:30:00Z");

        CommissionSummary expected = new CommissionSummary(
                5L, money("1250.50"), "LKR");

        when(commissionReportingService.getRecognizedCommission(from, NOW))
                .thenReturn(expected);

        assertSame(expected,
                facade.getMonthToDateRecognizedCommission());

        verify(commissionReportingService)
                .getRecognizedCommission(from, NOW);

        verifyNoInteractions(
                reportingService, transactionReportService);
    }

    @Test
    void monthToDateCommissionAtExactMonthStartReturnsZero() {

        Clock monthStart = Clock.fixed(
                Instant.parse("2026-11-30T18:30:00Z"),
                ZoneOffset.UTC);

        FinancialReportingFacade boundaryFacade =
                new FinancialReportingFacade(
                        reportingService,
                        transactionReportService,
                        commissionReportingService,
                        payoutQueryService,
                        payoutReportService,
                        reconciliationExportService,
                        monthStart);

        assertEquals(
                new CommissionSummary(0L, money("0.00"), "LKR"),
                boundaryFacade.getMonthToDateRecognizedCommission());

        verifyNoInteractions(commissionReportingService);
    }

    @Test
    void monthToDateCommissionPropagatesReportingFailure() {

        Instant from = Instant.parse("2026-11-30T18:30:00Z");

        when(commissionReportingService.getRecognizedCommission(from, NOW))
                .thenThrow(new IllegalStateException(
                        "Commission reporting unavailable"));

        assertThrows(
                IllegalStateException.class,
                facade::getMonthToDateRecognizedCommission);
    }

    @Test
    void categoryGrossSummariesDelegateWithoutRecalculation() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        List<CategoryGrossPaymentSummary> expected = List.of(
                new CategoryGrossPaymentSummary(
                        "category-001", 3L, money("4500.25"), "LKR"),
                new CategoryGrossPaymentSummary(
                        null, 2L, money("1500.50"), "LKR"));

        when(reportingService.getCategoryGrossPaymentSummaries(from, to))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getCategoryGrossPaymentSummaries(from, to));

        verify(reportingService)
                .getCategoryGrossPaymentSummaries(from, to);

        verifyNoMoreInteractions(reportingService);

        verifyNoInteractions(
                transactionReportService, commissionReportingService);
    }

    @Test
    void categoryGrossSummariesPreserveEmptyResults() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        when(reportingService.getCategoryGrossPaymentSummaries(from, to))
                .thenReturn(List.of());

        assertTrue(
                facade.getCategoryGrossPaymentSummaries(from, to)
                        .isEmpty());

        verify(reportingService)
                .getCategoryGrossPaymentSummaries(from, to);
    }

    @Test
    void categoryGrossSummariesPropagateReportingFailure() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        IllegalStateException expected =
                new IllegalStateException("Category reporting unavailable");

        when(reportingService.getCategoryGrossPaymentSummaries(from, to))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalStateException.class,
                        () -> facade.getCategoryGrossPaymentSummaries(
                                from, to)));
    }

    @Test
    void categoryTransactionReportDelegatesWithoutChangingArguments() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        AdminTransactionReportResponse expected =
                mock(AdminTransactionReportResponse.class);

        when(transactionReportService.getReport(
                from, to, 2, 20, "category-001"))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getTransactionReport(
                        from, to, 2, 20, "category-001"));

        verify(transactionReportService)
                .getReport(from, to, 2, 20, "category-001");

        verifyNoMoreInteractions(transactionReportService);

        verifyNoInteractions(
                reportingService, commissionReportingService);
    }

    @Test
    void categoryTransactionReportPreservesNullFilter() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        AdminTransactionReportResponse expected =
                mock(AdminTransactionReportResponse.class);

        when(transactionReportService.getReport(
                from, to, 0, 10, null))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getTransactionReport(from, to, 0, 10, null));

        verify(transactionReportService)
                .getReport(from, to, 0, 10, null);
    }

    @Test
    void categoryTransactionReportPropagatesInvalidCategory() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        IllegalArgumentException expected =
                new IllegalArgumentException(
                        "Category ID must not be blank");

        when(transactionReportService.getReport(
                from, to, 0, 10, " "))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalArgumentException.class,
                        () -> facade.getTransactionReport(
                                from, to, 0, 10, " ")));
    }

    @Test
    void categoryCsvExportDelegatesWithoutChangingArguments()
            throws IOException {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        facade.exportTransactionReportCsv(
                from, to, "category-001", writer);

        verify(transactionReportService)
                .exportCsv(from, to, "category-001", writer);

        verifyNoMoreInteractions(transactionReportService);

        verifyNoInteractions(
                reportingService, commissionReportingService);
    }

    @Test
    void categoryCsvExportPreservesNullFilter()
            throws IOException {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        facade.exportTransactionReportCsv(
                from, to, null, writer);

        verify(transactionReportService)
                .exportCsv(from, to, null, writer);
    }

    @Test
    void categoryCsvExportPropagatesWriterFailure()
            throws IOException {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        StringWriter writer = new StringWriter();

        IOException expected =
                new IOException("CSV writer unavailable");

        doThrow(expected)
                .when(transactionReportService)
                .exportCsv(from, to, "category-001", writer);

        assertSame(
                expected,
                assertThrows(
                        IOException.class,
                        () -> facade.exportTransactionReportCsv(
                                from, to, "category-001", writer)));
    }

    @Test
    void categoryPerformanceDelegatesWithoutRecalculation() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        List<CategoryFinancialPerformanceSummary> expected = List.of(
                new CategoryFinancialPerformanceSummary(
                        "category-001",
                        3L,
                        money("10000.00"),
                        2L,
                        money("3000.00"),
                        money("7000.00"),
                        money("1000.00"),
                        "LKR"),
                new CategoryFinancialPerformanceSummary(
                        null,
                        1L,
                        money("500.00"),
                        0L,
                        money("0.00"),
                        money("500.00"),
                        money("50.00"),
                        "LKR"));

        when(reportingService.getCategoryFinancialPerformanceSummaries(
                from, to))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getCategoryFinancialPerformanceSummaries(
                        from, to));

        verify(reportingService)
                .getCategoryFinancialPerformanceSummaries(from, to);

        verifyNoMoreInteractions(reportingService);

        verifyNoInteractions(
                transactionReportService, commissionReportingService);
    }

    @Test
    void categoryPerformancePreservesEmptyResults() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        when(reportingService.getCategoryFinancialPerformanceSummaries(
                from, to))
                .thenReturn(List.of());

        assertTrue(
                facade.getCategoryFinancialPerformanceSummaries(
                        from, to).isEmpty());

        verify(reportingService)
                .getCategoryFinancialPerformanceSummaries(from, to);

        verifyNoMoreInteractions(reportingService);

        verifyNoInteractions(
                transactionReportService, commissionReportingService);
    }

    @Test
    void categoryPerformancePropagatesInvalidReportingInterval() {

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-01T00:00:00Z");

        IllegalArgumentException expected =
                new IllegalArgumentException(
                        "From timestamp must be before to timestamp");

        when(reportingService.getCategoryFinancialPerformanceSummaries(
                from, to))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalArgumentException.class,
                        () -> facade
                                .getCategoryFinancialPerformanceSummaries(
                                        from, to)));

        verify(reportingService)
                .getCategoryFinancialPerformanceSummaries(from, to);

        verifyNoMoreInteractions(reportingService);

        verifyNoInteractions(
                transactionReportService, commissionReportingService);
    }

    @Test
    void categoryPerformancePropagatesFinancialIntegrityFailure() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        IllegalStateException expected =
                new IllegalStateException(
                        "Invalid category payment financial snapshot");

        when(reportingService.getCategoryFinancialPerformanceSummaries(
                from, to))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalStateException.class,
                        () -> facade
                                .getCategoryFinancialPerformanceSummaries(
                                        from, to)));

        verify(reportingService)
                .getCategoryFinancialPerformanceSummaries(from, to);

        verifyNoMoreInteractions(reportingService);

        verifyNoInteractions(
                transactionReportService, commissionReportingService);
    }

    @Test
    void payoutSummaryDelegatesWithoutRecalculation() {

        PayoutSummaryResponse expected =
                new PayoutSummaryResponse(5L, 2L, 12L, 1L);

        when(payoutQueryService.getSummary()).thenReturn(expected);

        assertSame(expected, facade.getPayoutSummary());

        verify(payoutQueryService).getSummary();

        verifyNoInteractions(
                reportingService,
                transactionReportService,
                commissionReportingService,
                payoutReportService,
                reconciliationExportService);
    }

    @Test
    void payoutReportPreservesRowsAndPaginationMetadata() {

        Instant from = NOW.minusSeconds(86400);
        Instant to = NOW.plusSeconds(1);

        AdminPayoutReportRow row = new AdminPayoutReportRow(
                "payout-001",
                "provider-001",
                money("5000.00"),
                "LKR",
                PayoutStatus.PAID,
                "transfer-001",
                NOW,
                NOW,
                NOW);

        when(payoutReportService.getReport(from, to, 1, 1))
                .thenReturn(new PageImpl<>(
                        List.of(row),
                        PageRequest.of(1, 1),
                        5L));

        AdminPayoutReportResponse result =
                facade.getPayoutReport(from, to, 1, 1);

        assertEquals(List.of(row), result.content());
        assertEquals(1, result.page());
        assertEquals(1, result.size());
        assertEquals(5L, result.totalElements());
        assertEquals(5, result.totalPages());

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.content().clear());

        verify(payoutReportService).getReport(from, to, 1, 1);
    }

    @Test
    void payoutReportPropagatesReportingFailure() {

        Instant from = NOW.minusSeconds(86400);

        IllegalStateException expected =
                new IllegalStateException("Payout reporting unavailable");

        when(payoutReportService.getReport(from, NOW, 0, 10))
                .thenThrow(expected);

        assertSame(expected, assertThrows(
                IllegalStateException.class,
                () -> facade.getPayoutReport(from, NOW, 0, 10)));
    }

    @Test
    void payoutCsvDelegatesWithoutChangingArguments()
            throws IOException {

        Instant from = NOW.minusSeconds(86400);
        StringWriter writer = new StringWriter();

        facade.exportPayoutReportCsv(from, NOW, writer);

        verify(reconciliationExportService)
                .exportPayoutCsv(from, NOW, writer);

        verifyNoMoreInteractions(reconciliationExportService);
        verifyNoInteractions(payoutReportService, payoutQueryService);
    }

    @Test
    void payoutCsvPropagatesWriterFailure() throws IOException {

        Instant from = NOW.minusSeconds(86400);
        StringWriter writer = new StringWriter();

        IOException expected =
                new IOException("Payout CSV writer unavailable");

        doThrow(expected)
                .when(reconciliationExportService)
                .exportPayoutCsv(from, NOW, writer);

        assertSame(expected, assertThrows(
                IOException.class,
                () -> facade.exportPayoutReportCsv(from, NOW, writer)));
    }

    @Test
    void constructorRejectsMissingPayoutQueryService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService,
                        transactionReportService,
                        commissionReportingService,
                        null,
                        payoutReportService,
                        reconciliationExportService,
                        FIXED_CLOCK));
    }

    @Test
    void constructorRejectsMissingPayoutReportService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService,
                        transactionReportService,
                        commissionReportingService,
                        payoutQueryService,
                        null,
                        reconciliationExportService,
                        FIXED_CLOCK));
    }

    @Test
    void constructorRejectsMissingReconciliationExportService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService,
                        transactionReportService,
                        commissionReportingService,
                        payoutQueryService,
                        payoutReportService,
                        null,
                        FIXED_CLOCK));
    }

    @Test
    void capturedSummaryDelegatesWithoutRecalculation() {

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        var expected =
                new AdminFinancialReportingService.CapturedFinancialSummary(
                        3L,
                        money("10000.00"),
                        money("1500.00"),
                        money("8500.00"),
                        money("1000.00"),
                        "LKR");

        when(reportingService.getCapturedFinancialSummary(from, to))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getCapturedFinancialSummary(from, to));

        verify(reportingService)
                .getCapturedFinancialSummary(from, to);

        verifyNoMoreInteractions(reportingService);
    }

    @Test
    void capturedSummaryPreservesEmptyFinancialTotals() {

        Instant from = NOW.minusSeconds(86400);

        var expected =
                new AdminFinancialReportingService.CapturedFinancialSummary(
                        0L,
                        money("0.00"),
                        money("0.00"),
                        money("0.00"),
                        money("0.00"),
                        "LKR");

        when(reportingService.getCapturedFinancialSummary(from, NOW))
                .thenReturn(expected);

        assertSame(
                expected,
                facade.getCapturedFinancialSummary(from, NOW));

        verify(reportingService)
                .getCapturedFinancialSummary(from, NOW);
    }

    @Test
    void capturedSummaryPropagatesInvalidReportingInterval() {

        Instant from = NOW;
        Instant to = NOW.minusSeconds(86400);

        IllegalArgumentException expected =
                new IllegalArgumentException("Invalid reporting interval");

        when(reportingService.getCapturedFinancialSummary(from, to))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalArgumentException.class,
                        () -> facade.getCapturedFinancialSummary(from, to)));

        verify(reportingService)
                .getCapturedFinancialSummary(from, to);
    }

    @Test
    void capturedSummaryPropagatesFinancialIntegrityFailure() {

        Instant from = NOW.minusSeconds(86400);

        IllegalStateException expected =
                new IllegalStateException(
                        "Invalid captured payment financial snapshot");

        when(reportingService.getCapturedFinancialSummary(from, NOW))
                .thenThrow(expected);

        assertSame(
                expected,
                assertThrows(
                        IllegalStateException.class,
                        () -> facade.getCapturedFinancialSummary(from, NOW)));

        verify(reportingService)
                .getCapturedFinancialSummary(from, NOW);
    }


    private void assertReportingWindow(
            String window,
            int days) {

        LocalDate to = TODAY.plusDays(1);
        LocalDate from = to.minusDays(days);

        Map<LocalDate, GrossPaymentSummary> expected = Map.of(TODAY,
                new GrossPaymentSummary(
                        2L, money("500.00"), "LKR"));

        when(reportingService.getDailyPaymentSummaries(
                from, to, COLOMBO))
                .thenReturn(expected);

        assertEquals(
                expected,
                facade.getPaymentsPerDay(window));

        verify(reportingService)
                .getDailyPaymentSummaries(
                        from, to, COLOMBO);
    }

    private static Payment seedPayment(
            String id,
            PaymentStatus status,
            String amount) {

        Payment payment = new Payment();

        payment.setId(id);
        payment.setBookingId("booking-" + id);
        payment.setCustomerId("customer-test");
        payment.setAmount(money(amount));
        payment.setCurrency("LKR");
        payment.setStatus(status);
        payment.setCreatedAt(NOW);

        return payment;
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}