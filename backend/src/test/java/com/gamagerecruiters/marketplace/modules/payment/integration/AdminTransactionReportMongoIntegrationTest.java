package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminTransactionReportService;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPORTING_TESTS",
        matches = "(?i)true")
class AdminTransactionReportMongoIntegrationTest {

    private static final String DATABASE_PREFIX = "wp07_transaction_reporting_";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant CREATED = Instant.parse("2026-11-15T10:00:00Z");

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private BookingFacade bookingFacade;
    private AdminTransactionReportService service;
    private String databaseName;

    @BeforeEach
    void setUp() {

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        mongoClient = MongoClients.create(
                System.getProperty("wp07.test.mongo.uri", "mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000"));

        mongoTemplate = new MongoTemplate(
                mongoClient, databaseName);

        bookingFacade = mock(BookingFacade.class);

        when(bookingFacade.getBookingParticipants(anyString()))
                .thenAnswer(invocation -> new BookingParticipants(
                        invocation.getArgument(0),
                        null,
                        "listing-1",
                        "customer-1",
                        "provider-1",
                        BookingStatus.CONFIRMED,
                        CREATED,
                        CREATED.plusSeconds(3600)));

        service = new AdminTransactionReportService(
                mongoTemplate, bookingFacade);
    }

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
            if (databaseName != null
                    && databaseName.startsWith(DATABASE_PREFIX)) {

                mongoClient.getDatabase(databaseName).drop();
            }
        } finally {
            mongoClient.close();
        }
    }

    @Test
    void returnsEmptyReportForEmptyDatabase() {

        var report = service.getReport(FROM, TO, 0, 10);

        assertTrue(report.rows().isEmpty());
        assertEquals(0L, report.totalElements());
        assertEquals(0L, report.totalPages());
        assertEquals(0L, report.summary().capturedTransactions());
        assertEquals(money("0.00"), report.summary().grossVolume());
        assertEquals(money("0.00"), report.summary().netVolume());
    }

    @Test
    void aggregatesDecimal128FinancialAmountsExactly() {

        insert(payment("p1", "CAPTURED",
                "1000.15", "0.00", "100.02",
                "LKR", CREATED, true));

        insert(payment("p2", "PARTIALLY_REFUNDED",
                "2000.25", "500.10", "200.03",
                "LKR", CREATED, true));

        var summary = service.getReport(
                FROM, TO, 0, 10).summary();

        assertEquals(2L, summary.totalTransactions());
        assertEquals(2L, summary.capturedTransactions());
        assertEquals(money("3000.40"), summary.grossVolume());
        assertEquals(money("500.10"), summary.refundVolume());
        assertEquals(money("2500.30"), summary.netVolume());

        assertEquals(money("300.05"),
                summary.totalPlatformCommissionCaptured());
    }

    @Test
    void excludesUncapturedTransactionsFromFinancialTotals() {

        insert(payment("p1", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true));

        insert(payment("p2", "FAILED",
                "2000.00", "0.00", "200.00",
                "LKR", CREATED, false));

        insert(payment("p3", "INITIATED",
                "3000.00", "0.00", "300.00",
                "LKR", CREATED, false));

        insert(payment("p4", "AUTHORIZED",
                "4000.00", "0.00", "400.00",
                "LKR", CREATED, false));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(4L, report.totalElements());
        assertEquals(4, report.rows().size());
        assertEquals(1L, report.summary().capturedTransactions());
        assertEquals(money("1000.00"),
                report.summary().grossVolume());
    }

    @Test
    void includesAllVerifiedCapturedStatuses() {

        List<String> statuses = List.of(
                "CAPTURED",
                "RELEASED",
                "REFUND_PENDING",
                "PARTIALLY_REFUNDED",
                "REFUNDED");

        for (int i = 0; i < statuses.size(); i++) {

            String status = statuses.get(i);

            String refunded = switch (status) {
                case "PARTIALLY_REFUNDED" -> "250.00";
                case "REFUNDED" -> "1000.00";
                default -> "0.00";
            };

            insert(payment("p" + i, status,
                    "1000.00", refunded, "100.00",
                    "LKR", CREATED, true));
        }

        var summary = service.getReport(
                FROM, TO, 0, 10).summary();

        assertEquals(5L, summary.capturedTransactions());
        assertEquals(money("5000.00"), summary.grossVolume());
        assertEquals(money("1250.00"), summary.refundVolume());
        assertEquals(money("3750.00"), summary.netVolume());
        assertEquals(money("500.00"),
                summary.totalPlatformCommissionCaptured());
    }

    @Test
    void excludesCapturedPaymentsWithoutVerifiedPaidTimestamp() {

        insert(payment("p1", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, false));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(1L, report.totalElements());
        assertEquals(0L, report.summary().capturedTransactions());
        assertEquals(money("0.00"),
                report.summary().grossVolume());
    }

    @Test
    void appliesInclusiveFromAndExclusiveToBoundaries() {

        insert(payment("before", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", FROM.minusSeconds(1), true));

        insert(payment("at-from", "CAPTURED",
                "2000.00", "0.00", "200.00",
                "LKR", FROM, true));

        insert(payment("before-to", "CAPTURED",
                "3000.00", "0.00", "300.00",
                "LKR", TO.minusSeconds(1), true));

        insert(payment("at-to", "CAPTURED",
                "4000.00", "0.00", "400.00",
                "LKR", TO, true));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(2L, report.totalElements());
        assertEquals(money("5000.00"),
                report.summary().grossVolume());

        assertEquals(List.of("before-to", "at-from"),
                report.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());
    }

    @Test
    void excludesUnsupportedCurrencies() {

        insert(payment("lkr-payment", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true));

        insert(payment("usd-payment", "CAPTURED",
                "5000.00", "0.00", "500.00",
                "USD", CREATED, true));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(1L, report.totalElements());
        assertEquals("lkr-payment",
                report.rows().get(0).transactionId());

        assertEquals(money("1000.00"),
                report.summary().grossVolume());
    }

    @Test
    void paginatesDeterministicallyWithoutChangingSummary() {

        for (int i = 1; i <= 5; i++) {

            insert(payment("p" + i, "CAPTURED",
                    "1000.00", "0.00", "100.00",
                    "LKR", CREATED, true));
        }

        var first = service.getReport(FROM, TO, 0, 2);
        var second = service.getReport(FROM, TO, 1, 2);
        var third = service.getReport(FROM, TO, 2, 2);

        assertEquals(5L, first.totalElements());
        assertEquals(3L, first.totalPages());

        assertEquals(List.of("p5", "p4"),
                first.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(List.of("p3", "p2"),
                second.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(List.of("p1"),
                third.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(first.summary(), second.summary());
        assertEquals(first.summary(), third.summary());

        assertEquals(money("5000.00"),
                first.summary().grossVolume());
    }

    @Test
    void mapsTrustedParticipantsAndLegacyCustomerIdentifiers() {

        Document document = payment("p1", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true);

        document.remove("customerId");

        insert(document);

        var row = service.getReport(
                FROM, TO, 0, 10).rows().get(0);

        assertEquals("p1", row.transactionId());
        assertEquals("booking-p1", row.bookingId());
        assertEquals("customer-1", row.customerId());
        assertEquals("provider-1", row.providerId());
        assertEquals(money("1000.00"), row.grossAmount());
        assertNull(row.paymentMethod());

        verify(bookingFacade)
                .getBookingParticipants("booking-p1");
    }

    @Test
    void mapsStoredPaymentMethod() {

        Document document = payment(
                "payment-method-p1",
                "CAPTURED",
                "1000.00",
                "0.00",
                "100.00",
                "LKR",
                CREATED,
                true).append("paymentMethod", "CARD");

        insert(document);

        var row = service.getReport(
                FROM, TO, 0, 10).rows().get(0);

        assertEquals("CARD", row.paymentMethod());
    }

    @Test
    void handlesLegacyMissingRefundAmount() {

        Document document = payment("p1", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true);

        document.remove("refundedAmount");

        insert(document);

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(money("0.00"),
                report.rows().get(0).refundedAmount());

        assertEquals(money("0.00"),
                report.summary().refundVolume());

        assertEquals(money("1000.00"),
                report.summary().netVolume());
    }

    @Test
    void reportDoesNotModifyStoredPayments() {

        insert(payment("p1", "PARTIALLY_REFUNDED",
                "1000.00", "200.00", "100.00",
                "LKR", CREATED, true));

        Document before = mongoTemplate
                .getCollection(collectionName())
                .find(new Document("_id", "p1"))
                .first();

        service.getReport(FROM, TO, 0, 10);

        Document after = mongoTemplate
                .getCollection(collectionName())
                .find(new Document("_id", "p1"))
                .first();

        assertNotNull(before);
        assertEquals(before, after);
    }

    @Test
    void filtersTransactionsByHistoricalCategoryAcrossPages() {

        insert(payment("p1", "CAPTURED",
                "1000.15", "0.00", "100.02",
                "LKR", CREATED, true)
                .append("categoryId", "category-001"));

        insert(payment("p2", "PARTIALLY_REFUNDED",
                "2000.25", "500.10", "200.03",
                "LKR", CREATED, true)
                .append("categoryId", "category-001"));

        insert(payment("p3", "FAILED",
                "3000.00", "0.00", "300.00",
                "LKR", CREATED, false)
                .append("categoryId", "category-001"));

        insert(payment("other-category", "CAPTURED",
                "9000.00", "0.00", "900.00",
                "LKR", CREATED, true)
                .append("categoryId", "category-002"));

        insert(payment("legacy", "CAPTURED",
                "8000.00", "0.00", "800.00",
                "LKR", CREATED, true));

        var first = service.getReport(
                FROM, TO, 0, 2, "category-001");

        var second = service.getReport(
                FROM, TO, 1, 2, "category-001");

        assertEquals(3L, first.totalElements());
        assertEquals(2L, first.totalPages());

        assertEquals(List.of("p3", "p2"),
                first.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(List.of("p1"),
                second.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(first.summary(), second.summary());

        assertEquals(3L, first.summary().totalTransactions());
        assertEquals(2L, first.summary().capturedTransactions());

        assertEquals(money("3000.40"),
                first.summary().grossVolume());

        assertEquals(money("500.10"),
                first.summary().refundVolume());

        assertEquals(money("2500.30"),
                first.summary().netVolume());

        assertEquals(money("300.05"),
                first.summary().totalPlatformCommissionCaptured());
    }

    @Test
    void categoryFilterPreservesCurrencyAndDateBoundaries() {

        insert(payment("at-from", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", FROM, true)
                .append("categoryId", "category-001"));

        insert(payment("before-to", "CAPTURED",
                "2000.00", "0.00", "200.00",
                "LKR", TO.minusSeconds(1), true)
                .append("categoryId", "category-001"));

        insert(payment("before-from", "CAPTURED",
                "9000.00", "0.00", "900.00",
                "LKR", FROM.minusSeconds(1), true)
                .append("categoryId", "category-001"));

        insert(payment("at-to", "CAPTURED",
                "9000.00", "0.00", "900.00",
                "LKR", TO, true)
                .append("categoryId", "category-001"));

        insert(payment("foreign-currency", "CAPTURED",
                "9000.00", "0.00", "900.00",
                "USD", CREATED, true)
                .append("categoryId", "category-001"));

        var report = service.getReport(
                FROM, TO, 0, 10, "category-001");

        assertEquals(2L, report.totalElements());

        assertEquals(List.of("before-to", "at-from"),
                report.rows().stream()
                        .map(row -> row.transactionId())
                        .toList());

        assertEquals(money("3000.00"),
                report.summary().grossVolume());
    }

    @Test
    void unfilteredReportsPreserveLegacyPayments() {

        insert(payment("known-category", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true)
                .append("categoryId", "category-001"));

        insert(payment("missing-category", "CAPTURED",
                "2000.00", "0.00", "200.00",
                "LKR", CREATED, true));

        insert(payment("null-category", "CAPTURED",
                "3000.00", "0.00", "300.00",
                "LKR", CREATED, true)
                .append("categoryId", null));

        var original = service.getReport(FROM, TO, 0, 10);

        var unfiltered = service.getReport(
                FROM, TO, 0, 10, null);

        var filtered = service.getReport(
                FROM, TO, 0, 10, "category-001");

        assertEquals(original, unfiltered);

        assertEquals(3L, unfiltered.totalElements());

        assertEquals(money("6000.00"),
                unfiltered.summary().grossVolume());

        assertEquals(1L, filtered.totalElements());

        assertEquals("known-category",
                filtered.rows().get(0).transactionId());

        assertEquals(money("1000.00"),
                filtered.summary().grossVolume());
    }

    @Test
    void unknownCategoryReturnsEmptyReport() {

        insert(payment("known-category", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true)
                .append("categoryId", "category-001"));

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
    void categoryFilteredCsvMatchesReportAndPreservesStoredPayments()
            throws java.io.IOException {

        insert(payment("selected-payment", "CAPTURED",
                "1000.00", "0.00", "100.00",
                "LKR", CREATED, true)
                .append("categoryId", "category-001"));

        insert(payment("excluded-payment", "CAPTURED",
                "2000.00", "0.00", "200.00",
                "LKR", CREATED, true)
                .append("categoryId", "category-002"));

        insert(payment("legacy-payment", "CAPTURED",
                "3000.00", "0.00", "300.00",
                "LKR", CREATED, true));

        var collection = mongoTemplate
                .getCollection(collectionName());

        var before = collection.find()
                .sort(new Document("_id", 1))
                .into(new java.util.ArrayList<Document>());

        var report = service.getReport(
                FROM, TO, 0, 10, "category-001");

        var writer = new java.io.StringWriter();

        service.exportCsv(
                FROM, TO, "category-001", writer);

        String csv = writer.toString();

        assertEquals(1L, report.totalElements());

        assertEquals("selected-payment",
                report.rows().get(0).transactionId());

        assertTrue(csv.contains("selected-payment"));
        assertFalse(csv.contains("excluded-payment"));
        assertFalse(csv.contains("legacy-payment"));

        assertEquals(2L, csv.lines().count());

        var unknownWriter = new java.io.StringWriter();

        service.exportCsv(
                FROM, TO, "unknown-category", unknownWriter);

        assertEquals(1L, unknownWriter.toString().lines().count());

        var unfilteredWriter = new java.io.StringWriter();

        service.exportCsv(
                FROM, TO, (String) null, unfilteredWriter);

        String unfilteredCsv = unfilteredWriter.toString();

        assertTrue(unfilteredCsv.contains("selected-payment"));
        assertTrue(unfilteredCsv.contains("excluded-payment"));
        assertTrue(unfilteredCsv.contains("legacy-payment"));

        assertEquals(4L, unfilteredCsv.lines().count());

        var after = collection.find()
                .sort(new Document("_id", 1))
                .into(new java.util.ArrayList<Document>());

        assertEquals(before, after);
    }

    private Document payment(
            String id,
            String status,
            String amount,
            String refunded,
            String commission,
            String currency,
            Instant createdAt,
            boolean captured) {

        Document document = new Document("_id", id)
                .append("bookingId", "booking-" + id)
                .append("customerId", "customer-1")
                .append("status", status)
                .append("currency", currency)
                .append("amount", decimal(amount))
                .append("refundedAmount", decimal(refunded))
                .append("commissionAmount", decimal(commission))
                .append("commissionRate", decimal("10.00"))
                .append("createdAt", Date.from(createdAt))
                .append("updatedAt", Date.from(createdAt));

        if (captured) {
            document.append("paidAt",
                    Date.from(createdAt.plusSeconds(1)));
        }

        return document;
    }

    private void insert(Document document) {
        mongoTemplate.getCollection(collectionName())
                .insertOne(document);
    }

    private String collectionName() {
        return mongoTemplate.getCollectionName(Payment.class);
    }

    private Decimal128 decimal(String value) {
        return new Decimal128(money(value));
    }

    private BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}