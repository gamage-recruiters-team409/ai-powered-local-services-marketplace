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

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService.CommissionSummary;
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
    private FinancialReportingFacade facade;

    @BeforeEach
    void setUp() {

        reportingService = mock(
                AdminFinancialReportingService.class);

        transactionReportService = mock(
                AdminTransactionReportService.class);

        commissionReportingService = mock(
                AdminCommissionReportingService.class);

        facade = new FinancialReportingFacade(
                reportingService, transactionReportService,
                commissionReportingService, FIXED_CLOCK);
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
                "", "14d", "quarter", "365d", "invalid")) {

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
                        null, transactionReportService, commissionReportingService, FIXED_CLOCK));
    }

    @Test
    void constructorRejectsMissingClock() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService, transactionReportService, commissionReportingService, null));
    }

    @Test
    void constructorRejectsMissingTransactionReportService() {

        assertThrows(
                NullPointerException.class,
                () -> new FinancialReportingFacade(
                        reportingService, null, commissionReportingService, FIXED_CLOCK));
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