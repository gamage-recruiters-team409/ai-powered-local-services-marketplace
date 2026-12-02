package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

@ExtendWith(MockitoExtension.class)
class AdminTransactionReportServiceTest {

    private static final int EXPECTED_CSV_CHARACTER_LIMIT = 8 * 1024 * 1024;

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant CREATED = Instant.parse("2026-11-15T10:00:00Z");

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private BookingFacade bookingFacade;

    private AdminTransactionReportService service;

    @BeforeEach
    void setUp() {
        service = new AdminTransactionReportService(
                mongoTemplate, bookingFacade);
    }

    private static final String CSV_HEADER =
            "transactionId,bookingId,customerId,providerId,"
                    + "grossAmount,refundedAmount,currency,paymentMethod,"
                    + "platformCommissionFee,status,createdAt,paidAt\r\n";

    @Test
    void exportsHeaderWhenNoTransactionsExist() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.empty());

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        assertEquals(CSV_HEADER, writer.toString());

        verifyNoInteractions(bookingFacade);
    }

    @Test
    void exportsVerifiedTransactionValues() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.of(payment("payment-1")));

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        String expectedRow =
                "\"payment-1\",\"booking-1\",\"customer-1\","
                        + "\"provider-1\",1000.00,200.00,\"LKR\",,"
                        + "100.00,\"PARTIALLY_REFUNDED\","
                        + "\"2026-11-15T10:00:00Z\","
                        + "\"2026-11-15T10:01:00Z\"\r\n";

        assertEquals(
                CSV_HEADER + expectedRow,
                writer.toString());
    }

    @Test
    void appliesCsvDateRangeCurrencyAndSorting() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.empty());

        service.exportCsv(FROM, TO, new StringWriter());

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).stream(
                captor.capture(), eq(Payment.class));

        Query query = captor.getValue();

        Document filter = query.getQueryObject();

        assertEquals("LKR", filter.getString("currency"));

        Document dateFilter =
                (Document) filter.get("createdAt");

        assertEquals(FROM, dateFilter.get("$gte"));
        assertEquals(TO, dateFilter.get("$lt"));

        assertEquals(-1, query.getSortObject().get("createdAt"));
        assertEquals(-1, query.getSortObject().get("id"));

        assertEquals(0L, query.getSkip());

        assertEquals(ReconciliationExportBudget.MAX_RECORDS + 1, query.getLimit());

        verifyNoMoreInteractions(mongoTemplate);
    }

    @Test
    void escapesCommasAndQuotesInCsvText() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.of(
                        payment("payment,\"quoted\"")));

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        assertTrue(writer.toString().startsWith(
                CSV_HEADER + "\"payment,\"\"quoted\"\"\","));
    }

    @Test
    void neutralizesSpreadsheetFormulaPrefixes() throws IOException {

        List<String> identifiers = List.of(
                "=1+1",
                "+1+1",
                "-1+1",
                "@SUM(1)",
                "  =1+1",
                "\tformula",
                "\rformula",
                "\nformula");

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(
                        identifiers.stream().map(this::payment));

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        for (String identifier : identifiers) {

            assertTrue(
                    writer.toString().contains(
                            "\"'" + identifier + "\","),
                    "Unsafe CSV prefix was not neutralized");
        }
    }

    @Test
    void exportsMissingOptionalValuesAsEmptyFields() throws IOException {

        Payment payment = payment("payment-1");

        payment.setPaidAt(null);
        payment.setRefundedAmount(null);
        payment.setStatus(PaymentStatus.INITIATED);

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.of(payment));

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        String expectedRow =
                "\"payment-1\",\"booking-1\",\"customer-1\","
                        + "\"provider-1\",1000.00,0.00,\"LKR\",,"
                        + "100.00,\"INITIATED\","
                        + "\"2026-11-15T10:00:00Z\",\r\n";

        assertEquals(
                CSV_HEADER + expectedRow,
                writer.toString());
    }

    @Test
    void reusesTrustedBookingLookupDuringCsvExport() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(Stream.of(
                        payment("payment-1"),
                        payment("payment-2")));

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(FROM, TO, writer);

        assertEquals(3L, writer.toString().lines().count());

        verify(bookingFacade, times(1))
                .getBookingParticipants("booking-1");
    }

    @Test
    void closesMongoStreamAfterSuccessfulExport() throws IOException {

        AtomicBoolean closed = new AtomicBoolean(false);

        Stream<Payment> stream = Stream
                .of(payment("payment-1"))
                .onClose(() -> closed.set(true));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(stream);

        stubBooking();

        service.exportCsv(FROM, TO, new StringWriter());

        assertTrue(closed.get());
    }

    @Test
    void closesMongoStreamWhenTransactionValidationFails() {

        AtomicBoolean closed = new AtomicBoolean(false);

        Payment payment = payment("payment-1");
        payment.setCustomerId("different-customer");

        Stream<Payment> stream = Stream
                .of(payment)
                .onClose(() -> closed.set(true));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(stream);

        stubBooking();

        assertThrows(
                IllegalStateException.class,
                () -> service.exportCsv(
                        FROM, TO, new StringWriter()));

        assertTrue(closed.get());
    }

    @Test
    void closesMongoStreamWhenWriterFailsWithoutClosingWriter()
            throws IOException {

        AtomicBoolean closed = new AtomicBoolean(false);

        Stream<Payment> stream = Stream
                .of(payment("payment-1"))
                .onClose(() -> closed.set(true));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(stream);

        stubBooking();

        Writer writer = mock(Writer.class);

        doAnswer(invocation -> {

            char[] characters = invocation.getArgument(0);
            int offset = invocation.getArgument(1);
            int length = invocation.getArgument(2);

            String value = new String(characters, offset, length);

            if (value.startsWith("\"payment-1\",")) {
                throw new IOException("CSV write failed");
            }

            return null;

        }).when(writer).write(any(char[].class), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());

        assertThrows(
                IOException.class,
                () -> service.exportCsv(FROM, TO, writer));

        assertTrue(closed.get());

        verify(writer, never()).close();
    }

    @Test
    void rejectsInvalidCsvDateRangesBeforeWriting() {

        StringWriter writer = new StringWriter();

        assertThrows(
                IllegalArgumentException.class,
                () -> service.exportCsv(TO, FROM, writer));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.exportCsv(FROM, FROM, writer));

        assertThrows(
                NullPointerException.class,
                () -> service.exportCsv(null, TO, writer));

        assertThrows(
                NullPointerException.class,
                () -> service.exportCsv(FROM, null, writer));

        assertEquals("", writer.toString());

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsMissingCsvWriterBeforeQueryingDatabase() {

        assertThrows(
                NullPointerException.class,
                () -> service.exportCsv(FROM, TO, null));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void returnsEmptyReportWhenNoTransactionsExist() {

        stubPage(0L, List.of());
        stubAggregation(null);

        var report = service.getReport(FROM, TO, 0, 10);

        assertTrue(report.rows().isEmpty());
        assertEquals(0L, report.totalElements());
        assertEquals(0L, report.totalPages());
        assertEquals(0L, report.summary().capturedTransactions());
        assertEquals(money("0.00"), report.summary().grossVolume());
        assertEquals(money("0.00"), report.summary().refundVolume());
        assertEquals(money("0.00"), report.summary().netVolume());
        assertEquals("LKR", report.summary().currency());

        verifyNoInteractions(bookingFacade);
    }

    @Test
    void mapsTransactionUsingTrustedBookingParticipants() {

        Payment payment = payment("payment-1");

        stubPage(1L, List.of(payment));
        stubBooking();
        stubAggregation(summary(
                1L, "1000.00", "200.00", "100.00"));

        var report = service.getReport(FROM, TO, 0, 10);
        var row = report.rows().get(0);

        assertEquals("payment-1", row.transactionId());
        assertEquals("booking-1", row.bookingId());
        assertEquals("customer-1", row.customerId());
        assertEquals("provider-1", row.providerId());
        assertEquals(money("1000.00"), row.grossAmount());
        assertEquals(money("200.00"), row.refundedAmount());
        assertEquals(money("100.00"), row.platformCommissionFee());
        assertEquals("LKR", row.currency());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, row.status());
        assertEquals(CREATED, row.createdAt());
        assertEquals(CREATED.plusSeconds(60), row.paidAt());
        assertNull(row.paymentMethod());
    }

    @Test
    void calculatesSummaryAcrossCompleteFilteredPopulation() {

        stubPage(25L, List.of());
        stubAggregation(summary(
                20L, "20000.00", "2500.00", "2000.00"));

        var report = service.getReport(FROM, TO, 3, 10);
        var totals = report.summary();

        assertEquals(25L, totals.totalTransactions());
        assertEquals(20L, totals.capturedTransactions());
        assertEquals(money("20000.00"), totals.grossVolume());
        assertEquals(money("2500.00"), totals.refundVolume());
        assertEquals(money("17500.00"), totals.netVolume());
        assertEquals(
                money("2000.00"),
                totals.totalPlatformCommissionCaptured());

        assertEquals(3L, report.totalPages());
        assertEquals(3, report.page());
        assertEquals(10, report.size());
    }

    @Test
    void appliesDateRangeCurrencySortingAndPagination() {

        stubPage(50L, List.of());
        stubAggregation(null);

        service.getReport(FROM, TO, 2, 10);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(Payment.class));

        Query query = captor.getValue();

        assertEquals(20L, query.getSkip());
        assertEquals(10, query.getLimit());

        Document filter = query.getQueryObject();

        assertEquals("LKR", filter.getString("currency"));

        Document dateFilter = (Document) filter.get("createdAt");

        assertEquals(FROM, dateFilter.get("$gte"));
        assertEquals(TO, dateFilter.get("$lt"));

        assertEquals(-1, query.getSortObject().get("createdAt"));
        assertEquals(-1, query.getSortObject().get("id"));
    }

    @Test
    void reusesBookingLookupForRepeatedPaymentAttempts() {

        stubPage(2L, List.of(
                payment("payment-1"),
                payment("payment-2")));

        stubBooking();
        stubAggregation(summary(
                2L, "2000.00", "400.00", "200.00"));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(2, report.rows().size());

        verify(bookingFacade, times(1))
                .getBookingParticipants("booking-1");
    }

    @Test
    void resolvesLegacyCustomerIdFromTrustedBooking() {

        Payment payment = payment("payment-1");
        payment.setCustomerId(null);

        stubPage(1L, List.of(payment));
        stubBooking();
        stubAggregation(summary(
                1L, "1000.00", "200.00", "100.00"));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(
                "customer-1",
                report.rows().get(0).customerId());
    }

    @Test
    void rejectsPaymentCustomerMismatch() {

        Payment payment = payment("payment-1");
        payment.setCustomerId("different-customer");

        stubPage(1L, List.of(payment));
        stubBooking();

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsMissingBookingParticipants() {

        stubPage(1L, List.of(payment("payment-1")));

        when(bookingFacade.getBookingParticipants("booking-1"))
                .thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsMismatchedBookingIdentifier() {

        stubPage(1L, List.of(payment("payment-1")));

        when(bookingFacade.getBookingParticipants("booking-1"))
                .thenReturn(new BookingParticipants(
                        "different-booking",
                        null,
                        "listing-1",
                        "customer-1",
                        "provider-1",
                        BookingStatus.CONFIRMED,
                        CREATED,
                        CREATED.plusSeconds(3600)));

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsMissingProviderIdentifier() {

        stubPage(1L, List.of(payment("payment-1")));

        when(bookingFacade.getBookingParticipants("booking-1"))
                .thenReturn(new BookingParticipants(
                        "booking-1",
                        null,
                        "listing-1",
                        "customer-1",
                        null,
                        BookingStatus.CONFIRMED,
                        CREATED,
                        CREATED.plusSeconds(3600)));

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsCommissionExceedingPaymentAmount() {

        Payment payment = payment("payment-1");
        payment.setCommissionAmount(money("1001.00"));

        stubPage(1L, List.of(payment));
        stubBooking();

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsRefundExceedingPaymentAmount() {

        Payment payment = payment("payment-1");
        payment.setRefundedAmount(money("1001.00"));

        stubPage(1L, List.of(payment));
        stubBooking();

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsInvalidMonetaryPrecision() {

        Payment payment = payment("payment-1");
        payment.setAmount(money("1000.001"));

        stubPage(1L, List.of(payment));
        stubBooking();

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void treatsMissingRefundAmountAsZero() {

        Payment payment = payment("payment-1");
        payment.setRefundedAmount(null);
        payment.setStatus(PaymentStatus.CAPTURED);

        stubPage(1L, List.of(payment));
        stubBooking();

        Document aggregation = summary(
                1L, "1000.00", "0.00", "100.00");

        aggregation.put("refundVolume", 0);

        stubAggregation(aggregation);

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(
                money("0.00"),
                report.rows().get(0).refundedAmount());

        assertEquals(
                money("1000.00"),
                report.summary().netVolume());
    }

    @Test
    void returnsZeroNetVolumeForFullyRefundedCaptures() {

        stubPage(1L, List.of());
        stubAggregation(summary(
                1L, "1000.00", "1000.00", "100.00"));

        var report = service.getReport(FROM, TO, 1, 10);

        assertEquals(
                money("0.00"),
                report.summary().netVolume());
    }

    @Test
    void rejectsInvalidAggregatedRefundVolume() {

        stubPage(1L, List.of());
        stubAggregation(summary(
                1L, "1000.00", "1001.00", "100.00"));

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsInvalidAggregatedCommission() {

        stubPage(1L, List.of());
        stubAggregation(summary(
                1L, "1000.00", "0.00", "1001.00"));

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsInvalidAggregationCount() {

        stubPage(1L, List.of());
        stubAggregation(summary(
                0L, "1000.00", "0.00", "100.00"));

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void rejectsInvalidAggregationMoneyType() {

        stubPage(1L, List.of());

        Document aggregation = summary(
                1L, "1000.00", "0.00", "100.00");

        aggregation.put("grossVolume", "1000.00");

        stubAggregation(aggregation);

        assertThrows(IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void returnsZeroFinancialTotalsForUncapturedTransactions() {

        stubPage(5L, List.of());
        stubAggregation(null);

        var report = service.getReport(FROM, TO, 1, 10);

        assertEquals(5L, report.summary().totalTransactions());
        assertEquals(0L, report.summary().capturedTransactions());
        assertEquals(money("0.00"), report.summary().grossVolume());
        assertEquals(money("0.00"), report.summary().netVolume());
    }

    @Test
    void returnsImmutableReportRows() {

        stubPage(1L, List.of(payment("payment-1")));
        stubBooking();
        stubAggregation(summary(
                1L, "1000.00", "200.00", "100.00"));

        var report = service.getReport(FROM, TO, 0, 10);

        assertThrows(
                UnsupportedOperationException.class,
                () -> report.rows().clear());
    }

    @Test
    void rejectsNullFromTimestamp() {

        assertThrows(NullPointerException.class,
                () -> service.getReport(null, TO, 0, 10));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsNullToTimestamp() {

        assertThrows(NullPointerException.class,
                () -> service.getReport(FROM, null, 0, 10));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsEmptyDateRange() {

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, FROM, 0, 10));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsReversedDateRange() {

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(TO, FROM, 0, 10));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsNegativePage() {

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, TO, -1, 10));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsZeroPageSize() {

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, TO, 0, 0));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsPageSizeAboveMaximum() {

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, TO, 0, 101));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void acceptsMaximumPageSize() {

        stubPage(0L, List.of());
        stubAggregation(null);

        var report = service.getReport(FROM, TO, 0, 100);

        assertEquals(100, report.size());
    }

    @Test
    void rejectsNullConstructorDependencies() {

        assertThrows(NullPointerException.class,
                () -> new AdminTransactionReportService(
                        null, bookingFacade));

        assertThrows(NullPointerException.class,
                () -> new AdminTransactionReportService(
                        mongoTemplate, null));
    }

    @Test
    void rejectsExcessivePaginationOffsetBeforeQuerying() {
        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, TO, 1001, 100));

        assertThrows(IllegalArgumentException.class,
                () -> service.getReport(FROM, TO, Integer.MAX_VALUE, 100));

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void acceptsMaximumPaginationOffset() {
        stubPage(0L, List.of());
        stubAggregation(null);

        service.getReport(FROM, TO, 1000, 100);

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(Payment.class));

        assertEquals(100_000L, captor.getValue().getSkip());
    }

    @Test
    void appliesCategoryFilterToCountAndPaginatedRows() {

        stubPage(25L, List.of());
        stubAggregation(null);

        var report = service.getReport(
                FROM, TO, 2, 10, "category-001");

        ArgumentCaptor<Query> countCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Query> pageCaptor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).count(
                countCaptor.capture(), eq(Payment.class));

        verify(mongoTemplate).find(
                pageCaptor.capture(), eq(Payment.class));

        Document countFilter = countCaptor.getValue().getQueryObject();
        Query pageQuery = pageCaptor.getValue();

        assertEquals("category-001",
                countFilter.getString("categoryId"));

        assertEquals("LKR", countFilter.getString("currency"));

        Document dates = countFilter.get("createdAt", Document.class);

        assertEquals(FROM, dates.get("$gte"));
        assertEquals(TO, dates.get("$lt"));

        assertEquals(countFilter, pageQuery.getQueryObject());

        assertEquals(20L, pageQuery.getSkip());
        assertEquals(10, pageQuery.getLimit());

        assertEquals(-1, pageQuery.getSortObject().get("createdAt"));
        assertEquals(-1, pageQuery.getSortObject().get("id"));

        assertEquals(25L, report.totalElements());
        assertEquals(3L, report.totalPages());
    }

    @Test
    void appliesCategoryFilterToCompleteFinancialSummary() {

        stubPage(3L, List.of());

        stubAggregation(summary(
                2L, "3000.00", "500.00", "300.00"));

        var report = service.getReport(
                FROM, TO, 1, 2, "category-001");

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        Document match = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT)
                .get(0)
                .get("$match", Document.class);

        assertEquals("category-001",
                match.getString("categoryId"));

        assertEquals("LKR", match.getString("currency"));

        Document dates = match.get("createdAt", Document.class);

        assertEquals(FROM, dates.get("$gte"));
        assertEquals(TO, dates.get("$lt"));

        Document paidAt = match.get("paidAt", Document.class);

        assertTrue(paidAt.containsKey("$ne"));
        assertNull(paidAt.get("$ne"));

        assertTrue(match.containsKey("status"));

        assertEquals(3L, report.summary().totalTransactions());
        assertEquals(2L, report.summary().capturedTransactions());

        assertEquals(money("3000.00"),
                report.summary().grossVolume());

        assertEquals(money("500.00"),
                report.summary().refundVolume());

        assertEquals(money("2500.00"),
                report.summary().netVolume());

        assertEquals(money("300.00"),
                report.summary().totalPlatformCommissionCaptured());
    }

    @Test
    void preservesUnfilteredReportWhenCategoryIsNull() {

        stubPage(0L, List.of());
        stubAggregation(null);

        service.getReport(FROM, TO, 0, 10, null);

        ArgumentCaptor<Query> countCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Query> pageCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Aggregation> aggregationCaptor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).count(
                countCaptor.capture(), eq(Payment.class));

        verify(mongoTemplate).find(
                pageCaptor.capture(), eq(Payment.class));

        verify(mongoTemplate).aggregate(
                aggregationCaptor.capture(),
                eq(Payment.class),
                eq(Document.class));

        assertFalse(countCaptor.getValue()
                .getQueryObject().containsKey("categoryId"));

        assertFalse(pageCaptor.getValue()
                .getQueryObject().containsKey("categoryId"));

        Document match = aggregationCaptor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT)
                .get(0)
                .get("$match", Document.class);

        assertFalse(match.containsKey("categoryId"));
    }

    @Test
    void returnsEmptyReportForCategoryWithoutTransactions() {

        stubPage(0L, List.of());
        stubAggregation(null);

        var report = service.getReport(
                FROM, TO, 0, 10, "unknown-category");

        assertTrue(report.rows().isEmpty());
        assertEquals(0L, report.totalElements());
        assertEquals(0L, report.totalPages());

        assertEquals(0L,
                report.summary().capturedTransactions());

        assertEquals(money("0.00"),
                report.summary().grossVolume());

        assertEquals(money("0.00"),
                report.summary().netVolume());
    }

    @Test
    void rejectsBlankReportCategoryBeforeDatabaseAccess() {

        for (String categoryId : List.of("", " ", "\t", "\n")) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> service.getReport(
                            FROM, TO, 0, 10, categoryId));
        }

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void appliesCategoryFilterToCsvExport() throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(java.util.stream.Stream.empty());

        service.exportCsv(
                FROM, TO, "category-001", new StringWriter());

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).stream(
                captor.capture(), eq(Payment.class));

        Query query = captor.getValue();
        Document filter = query.getQueryObject();

        assertEquals("category-001",
                filter.getString("categoryId"));

        assertEquals("LKR", filter.getString("currency"));

        Document dates = filter.get("createdAt", Document.class);

        assertEquals(FROM, dates.get("$gte"));
        assertEquals(TO, dates.get("$lt"));

        assertEquals(-1, query.getSortObject().get("createdAt"));
        assertEquals(-1, query.getSortObject().get("id"));

        assertTrue(query.getLimit() > 0);

        verifyNoInteractions(bookingFacade);
    }

    @Test
    void preservesUnfilteredCsvExportWhenCategoryIsNull()
            throws IOException {

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(java.util.stream.Stream.empty());

        service.exportCsv(
                FROM, TO, (String) null, new StringWriter());

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).stream(
                captor.capture(), eq(Payment.class));

        assertFalse(captor.getValue()
                .getQueryObject().containsKey("categoryId"));
    }

    @Test
    void rejectsBlankCsvCategoryBeforeWritingOrDatabaseAccess() {

        StringWriter writer = new StringWriter();

        for (String categoryId : List.of("", " ", "\t", "\n")) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> service.exportCsv(
                            FROM, TO, categoryId, writer));
        }

        assertEquals("", writer.toString());

        verifyNoInteractions(mongoTemplate, bookingFacade);
    }

    @Test
    void rejectsOversizedStandaloneCsvExport() throws IOException {

        assertStandaloneCsvOutputLimit(null);
    }

    @Test
    void rejectsOversizedCategoryCsvExport() throws IOException {

        assertStandaloneCsvOutputLimit("category-001");
    }

    private void assertStandaloneCsvOutputLimit(String categoryId) throws IOException {

        AtomicBoolean closed = new AtomicBoolean(false);

        Payment oversized = payment(
                "x".repeat(
                        EXPECTED_CSV_CHARACTER_LIMIT));

        oversized.setCategoryId("category-001");

        Stream<Payment> stream = Stream.of(oversized)
                .onClose(() -> closed.set(true));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(stream);

        stubBooking();

        Writer writer = mock(Writer.class);

        var exception = assertThrows(
                com.gamagerecruiters.marketplace.common.exception.ApiException.class,
                () -> {
                    if (categoryId == null) {
                        service.exportCsv(FROM, TO, writer);
                    } else {
                        service.exportCsv(
                                FROM, TO, categoryId, writer);
                    }
                });

        assertEquals(
                "EXPORT_LIMIT_EXCEEDED",
                exception.getErrorCode());

        assertEquals(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                exception.getStatus());

        assertTrue(closed.get());

        verify(writer, never()).close();
    }

    @Test
    void preservesSharedReconciliationCsvOutputBudget()
            throws IOException {

        AtomicBoolean closed = new AtomicBoolean(false);

        Payment oversized = payment(
                "x".repeat(
                        EXPECTED_CSV_CHARACTER_LIMIT));

        Stream<Payment> stream = Stream.of(oversized)
                .onClose(() -> closed.set(true));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payment.class)))
                .thenReturn(stream);

        stubBooking();

        StringWriter writer = new StringWriter();

        service.exportCsv(
                FROM,
                TO,
                writer,
                new ReconciliationExportBudget());

        assertTrue(writer.getBuffer().length()
                > EXPECTED_CSV_CHARACTER_LIMIT);

        assertTrue(closed.get());
    }


    private void stubPage(
            long count,
            List<Payment> payments) {

        when(mongoTemplate.count(
                any(Query.class), eq(Payment.class)))
                .thenReturn(count);

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(payments);
    }

    private void stubBooking() {

        when(bookingFacade.getBookingParticipants("booking-1"))
                .thenReturn(new BookingParticipants(
                        "booking-1",
                        null,
                        "listing-1",
                        "customer-1",
                        "provider-1",
                        BookingStatus.CONFIRMED,
                        CREATED,
                        CREATED.plusSeconds(3600)));
    }

    private void stubAggregation(Document result) {

        List<Document> results = result == null
                ? List.of()
                : List.of(result);

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenReturn(new AggregationResults<>(
                        results, new Document()));
    }

    private Document summary(
            long count,
            String gross,
            String refund,
            String commission) {

        return new Document("capturedCount", count)
                .append("grossVolume",
                        new Decimal128(money(gross)))
                .append("refundVolume",
                        new Decimal128(money(refund)))
                .append("capturedCommission",
                        new Decimal128(money(commission)));
    }

    private Payment payment(String id) {

        Payment payment = new Payment();

        payment.setId(id);
        payment.setBookingId("booking-1");
        payment.setCustomerId("customer-1");
        payment.setCurrency("LKR");
        payment.setAmount(money("1000.00"));
        payment.setCommissionAmount(money("100.00"));
        payment.setRefundedAmount(money("200.00"));
        payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        payment.setCreatedAt(CREATED);
        payment.setPaidAt(CREATED.plusSeconds(60));

        return payment;
    }

    private BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}