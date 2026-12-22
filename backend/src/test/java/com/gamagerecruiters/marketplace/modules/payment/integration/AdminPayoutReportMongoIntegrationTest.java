package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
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
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;
import com.gamagerecruiters.marketplace.modules.payment.initializer.PayoutIndexInitializer;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminPayoutReportService;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminReconciliationExportService;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminTransactionReportService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

/**
 * Verifies payout reporting against real MongoDB without Docker.
 *
 * Every test uses a dedicated temporary database.
 * Application databases are never modified.
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "WP07_LOCAL_REPORTING_TESTS", matches = "(?i)true")
class AdminPayoutReportMongoIntegrationTest {

    private static final String DATABASE_PREFIX = "wp07_payout_reporting_";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant CREATED = Instant.parse("2026-11-15T10:00:00Z");

    private MongoClient client;
    private String databaseName;
    private MongoTemplate template;

    private AdminPayoutReportService service;
    private AdminReconciliationExportService exportService;

    @BeforeEach
    void setUp() {

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://127.0.0.1:27017"
                        + "/?serverSelectionTimeoutMS=5000");

        template = new MongoTemplate(
                new SimpleMongoClientDatabaseFactory(
                        client, databaseName));

        service = new AdminPayoutReportService(template);

        exportService = new AdminReconciliationExportService(
                template,
                mock(AdminTransactionReportService.class));
    }

    @AfterEach
    void tearDown() {

        if (client != null) {
            try {
                if (databaseName != null
                        && databaseName.startsWith(DATABASE_PREFIX)) {

                    client.getDatabase(databaseName).drop();
                }
            } finally {
                client.close();
            }
        }
    }

    @Test
    void returnsEmptyReportAndHeaderOnlyCsv()
            throws IOException {

        var report = service.getReport(FROM, TO, 0, 10);

        assertTrue(report.isEmpty());
        assertEquals(0L, report.getTotalElements());
        assertEquals(0, report.getTotalPages());

        String csv = exportCsv();

        assertEquals(1L, csv.lines().count());

        assertEquals(
                "payoutId,providerId,amount,currency,status,"
                        + "transferReference,createdAt,updatedAt,paidAt",
                csv.lines().findFirst().orElseThrow());
    }

    @Test
    void appliesInclusiveStartAndExclusiveEndBoundaries() {

        insert(payout("before-from", "PENDING",
                "5000.00", "LKR", FROM.minusMillis(1)));

        insert(payout("at-from", "PENDING",
                "6000.00", "LKR", FROM));

        insert(payout("before-to", "PAID",
                "7000.00", "LKR", TO.minusMillis(1)));

        insert(payout("at-to", "PAID",
                "8000.00", "LKR", TO));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(2L, report.getTotalElements());

        assertEquals(
                List.of("before-to", "at-from"),
                report.getContent().stream()
                        .map(AdminPayoutReportRow::payoutId)
                        .toList());
    }

    @Test
    void excludesUnsupportedCurrencies() {

        insert(payout("lkr-payout", "PENDING",
                "5000.00", "LKR", CREATED));

        insert(payout("usd-payout", "PENDING",
                "5000.00", "USD", CREATED));

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(1L, report.getTotalElements());

        assertEquals(
                "lkr-payout",
                report.getContent().get(0).payoutId());
    }

    @Test
    void preservesAllPersistedPayoutStatuses() {

        for (PayoutStatus status : PayoutStatus.values()) {

            insert(payout(
                    "payout-" + status.name(),
                    status.name(),
                    "7500.50",
                    "LKR",
                    CREATED));
        }

        var report = service.getReport(FROM, TO, 0, 10);

        assertEquals(
                (long) PayoutStatus.values().length,
                report.getTotalElements());

        for (PayoutStatus status : PayoutStatus.values()) {

            assertTrue(report.getContent().stream()
                    .anyMatch(row -> row.status() == status));
        }
    }

    @Test
    void preservesExactDecimal128AmountsAndPaidDetails() {

        insert(payout("paid-payout", "PAID",
                "7500.15", "LKR", CREATED));

        var row = service.getReport(FROM, TO, 0, 10)
                .getContent().get(0);

        assertEquals(
                new BigDecimal("7500.15"),
                row.amount());

        assertEquals(PayoutStatus.PAID, row.status());
        assertEquals("provider-1", row.providerId());
        assertEquals("LKR", row.currency());

        assertEquals(CREATED, row.createdAt());

        assertEquals(
                CREATED.plusSeconds(60),
                row.paidAt());

        assertEquals(
                "BANK-paid-payout",
                row.transferReference());
    }

    @Test
    void paginatesDeterministicallyUsingIdTieBreaker() {

        for (int i = 1; i <= 5; i++) {

            insert(payout("p" + i, "PENDING",
                    "5000.00", "LKR", CREATED));
        }

        var first = service.getReport(FROM, TO, 0, 2);
        var second = service.getReport(FROM, TO, 1, 2);
        var third = service.getReport(FROM, TO, 2, 2);

        assertEquals(5L, first.getTotalElements());
        assertEquals(5L, second.getTotalElements());
        assertEquals(5L, third.getTotalElements());

        assertEquals(3, first.getTotalPages());

        assertEquals(
                List.of("p5", "p4"),
                first.getContent().stream()
                        .map(AdminPayoutReportRow::payoutId)
                        .toList());

        assertEquals(
                List.of("p3", "p2"),
                second.getContent().stream()
                        .map(AdminPayoutReportRow::payoutId)
                        .toList());

        assertEquals(
                List.of("p1"),
                third.getContent().stream()
                        .map(AdminPayoutReportRow::payoutId)
                        .toList());
    }

    @Test
    void outOfRangePagePreservesTotalElements() {

        insert(payout("p1", "PENDING",
                "5000.00", "LKR", CREATED));

        insert(payout("p2", "PAID",
                "6000.00", "LKR", CREATED));

        var report = service.getReport(FROM, TO, 5, 1);

        assertTrue(report.isEmpty());
        assertEquals(2L, report.getTotalElements());
        assertEquals(2, report.getTotalPages());
    }

    @Test
    void csvMatchesJsonFilteringAndOrdering()
            throws IOException {

        insert(payout("p1", "PENDING",
                "5000.15", "LKR", FROM));

        insert(payout("p2", "PAID",
                "7500.25", "LKR", CREATED));

        insert(payout("p3", "FAILED",
                "9000.35", "LKR", CREATED));

        insert(payout("excluded-currency", "PENDING",
                "6000.00", "USD", CREATED));

        insert(payout("excluded-date", "PAID",
                "6000.00", "LKR", TO));

        var report = service.getReport(FROM, TO, 0, 10);

        List<String> lines = exportCsv().lines().toList();

        assertEquals(
                report.getTotalElements() + 1,
                (long) lines.size());

        for (int i = 0; i < report.getContent().size(); i++) {

            AdminPayoutReportRow row = report.getContent().get(i);

            String line = lines.get(i + 1);

            assertTrue(line.startsWith(
                    "\"" + row.payoutId() + "\","));

            assertTrue(line.contains(
                    row.amount().toPlainString()));

            assertTrue(line.contains(row.currency()));

            assertTrue(line.contains(row.status().name()));
        }

        String csv = String.join("\n", lines);

        assertFalse(csv.contains("excluded-currency"));
        assertFalse(csv.contains("excluded-date"));
    }

    @Test
    void protectsCsvAgainstSpreadsheetFormulaInjection()
            throws IOException {

        Document document = payout(
                "formula-test",
                "PAID",
                "5000.00",
                "LKR",
                CREATED);

        document.put("providerId", "=1+1");
        document.put("transferReference", "@SUM(1,2)");

        insert(document);

        var row = service.getReport(FROM, TO, 0, 10)
                .getContent().get(0);

        // JSON preserves the original persisted values.
        assertEquals("=1+1", row.providerId());
        assertEquals("@SUM(1,2)", row.transferReference());

        String csv = exportCsv();

        // CSV neutralizes formula-like text fields.
        assertTrue(csv.contains("\"'=1+1\""));
        assertTrue(csv.contains("\"'@SUM(1,2)\""));
    }

    @Test
    void rejectsInvalidPersistedAmountInJsonAndCsv() {

        insert(payout("invalid-payout", "PENDING",
                "-5000.00", "LKR", CREATED));

        assertThrows(
                IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));

        assertThrows(
                IllegalStateException.class,
                this::exportCsv);
    }

    @Test
    void reportingDoesNotModifyStoredPayouts()
            throws IOException {

        insert(payout("p1", "PAID",
                "7500.50", "LKR", CREATED));

        var collection = template.getCollection(
                template.getCollectionName(Payout.class));

        var before = collection.find()
                .sort(new Document("_id", 1))
                .into(new ArrayList<Document>());

        service.getReport(FROM, TO, 0, 10);
        exportCsv();

        var after = collection.find()
                .sort(new Document("_id", 1))
                .into(new ArrayList<Document>());

        assertEquals(before, after);
    }

    @Test
    void provisionsReportingIndexIdempotently() {

        PayoutIndexInitializer initializer = new PayoutIndexInitializer(template);

        initializer.initializeIndexes();
        initializer.initializeIndexes();

        var indexes = template.getCollection(
                template.getCollectionName(Payout.class))
                .listIndexes()
                .into(new ArrayList<Document>());

        Document index = indexes.stream()
                .filter(item -> "currency_1_createdAt_-1__id_-1"
                        .equals(item.getString("name")))
                .findFirst()
                .orElseThrow();

        Document expected = new Document("currency", 1)
                .append("createdAt", -1)
                .append("_id", -1);

        Document actual = index.get("key", Document.class);

        assertEquals(
                new ArrayList<>(expected.entrySet()),
                new ArrayList<>(actual.entrySet()));

        assertNotEquals(Boolean.TRUE, index.get("unique"));

        assertFalse(index.containsKey("partialFilterExpression"));
        assertFalse(index.containsKey("sparse"));
        assertFalse(index.containsKey("expireAfterSeconds"));
        assertNotEquals(Boolean.TRUE, index.get("hidden"));
    }

    @Test
    void preservesIncompatibleReportingIndexOnStartupFailure() {

        var collection = template.getCollection(
                template.getCollectionName(Payout.class));

        String indexName = "currency_1_createdAt_-1__id_-1";

        Document incompatibleKey = new Document("currency", 1)
                .append("createdAt", 1)
                .append("_id", -1);

        collection.createIndex(
                incompatibleKey,
                new com.mongodb.client.model.IndexOptions()
                        .name(indexName));

        PayoutIndexInitializer initializer = new PayoutIndexInitializer(template);

        assertThrows(
                IllegalStateException.class,
                initializer::initializeIndexes);

        Document existing = collection.listIndexes()
                .into(new ArrayList<Document>())
                .stream()
                .filter(index -> indexName.equals(index.getString("name")))
                .findFirst()
                .orElseThrow();

        assertEquals(
                incompatibleKey,
                existing.get("key", Document.class));
    }

    private String exportCsv() throws IOException {

        StringWriter writer = new StringWriter();

        exportService.exportPayoutCsv(FROM, TO, writer);

        return writer.toString();
    }

    private Document payout(
            String id,
            String status,
            String amount,
            String currency,
            Instant createdAt) {

        Instant updatedAt = createdAt.plusSeconds(60);

        Document document = new Document("_id", id)
                .append("requestKey", "request-" + id)
                .append("providerId", "provider-1")
                .append("amount",
                        new Decimal128(new BigDecimal(amount)))
                .append("currency", currency)
                .append("status", status)
                .append("createdAt", Date.from(createdAt))
                .append("updatedAt", Date.from(updatedAt));

        if ("PAID".equals(status)) {

            document.append(
                    "paidAt", Date.from(updatedAt));

            document.append(
                    "transferReference", "BANK-" + id);
        }

        return document;
    }

    private void insert(Document document) {

        template.getCollection(
                template.getCollectionName(Payout.class))
                .insertOne(document);
    }
}