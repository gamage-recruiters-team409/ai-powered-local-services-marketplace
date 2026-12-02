package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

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
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.initializer.EarningsLedgerIndexInitializer;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminCommissionReportingService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderItemizedEarningsService;
import com.gamagerecruiters.marketplace.modules.payment.service.RefundCommissionCalculator;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPORTING_TESTS",
        matches = "(?i)true")
class AdminCommissionReportingMongoIntegrationTest {

    private static final String DATABASE_PREFIX = "wp07_commission_reporting_";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant RECOGNIZED_AT = Instant.parse("2026-11-15T10:00:00Z");

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private AdminCommissionReportingService service;
    private String databaseName;

    @BeforeEach
    void setUp() {

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        mongoClient = MongoClients.create(
                "mongodb://127.0.0.1:27017/"
                        + "?serverSelectionTimeoutMS=5000");

        mongoTemplate = new MongoTemplate(
                mongoClient, databaseName);

        MongoRepositoryFactory factory = new MongoRepositoryFactory(mongoTemplate);

        EarningsLedgerRepository ledgerRepository = factory.getRepository(EarningsLedgerRepository.class);

        PaymentRepository paymentRepository = factory.getRepository(PaymentRepository.class);

        ProviderItemizedEarningsService itemizedService = new ProviderItemizedEarningsService(
                ledgerRepository,
                paymentRepository,
                new RefundCommissionCalculator());

        service = new AdminCommissionReportingService(
                mongoTemplate, itemizedService);

        new EarningsLedgerIndexInitializer(mongoTemplate)
                .initializeIndexes();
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
    void returnsZeroForEmptyDatabase() {

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(0L, result.recognizedPaymentCount());
        assertEquals(money("0.00"), result.amount());
        assertEquals("LKR", result.currency());
    }

    @Test
    void calculatesCommissionFromActualPaymentSnapshot() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "0.00",
                "CAPTURED", RECOGNIZED_AT);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("100.00"), result.amount());
    }

    @Test
    void calculatesProportionalCommissionAfterPartialRefund() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "500.00",
                "PARTIALLY_REFUNDED", RECOGNIZED_AT);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("50.00"), result.amount());
    }

    @Test
    void fullyRefundedPaymentRetainsNoCommission() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "1000.00",
                "REFUNDED", RECOGNIZED_AT);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("0.00"), result.amount());
    }

    @Test
    void aggregatesMultipleProvidersWithExactDecimalAmounts() {

        seed("p1", "provider-1",
                "1000.00", "100.15", "0.00",
                "CAPTURED", RECOGNIZED_AT);

        seed("p2", "provider-2",
                "2000.00", "200.25", "0.00",
                "RELEASED", RECOGNIZED_AT);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(2L, result.recognizedPaymentCount());
        assertEquals(money("300.40"), result.amount());
    }

    @Test
    void filtersByRecognitionDateWithExclusiveEnd() {

        seed("before", "provider-1",
                "1000.00", "100.00", "0.00",
                "CAPTURED", FROM.minusSeconds(1));

        seed("at-from", "provider-1",
                "1000.00", "200.00", "0.00",
                "CAPTURED", FROM);

        seed("before-to", "provider-2",
                "1000.00", "300.00", "0.00",
                "CAPTURED", TO.minusSeconds(1));

        seed("at-to", "provider-2",
                "1000.00", "400.00", "0.00",
                "CAPTURED", TO);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(2L, result.recognizedPaymentCount());
        assertEquals(money("500.00"), result.amount());
    }

    @Test
    void excludesPaymentsWithoutRecognitionEvents() {

        insertPayment(payment(
                "p1", "1000.00", "100.00",
                "0.00", "CAPTURED"));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(0L, result.recognizedPaymentCount());
        assertEquals(money("0.00"), result.amount());
    }

    @Test
    void ignoresBalanceTransferAndPayoutEvents() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "0.00",
                "RELEASED", RECOGNIZED_AT);

        Document available = recognition(
                "p1", "provider-1",
                "900.00", RECOGNIZED_AT);

        available.put("_id", "available-p1");
        available.put("eventKey", "earning-available:p1");
        available.put("eventType", "EARNING_AVAILABLE");

        insertLedger(available);

        Document payout = recognition(
                "p1", "provider-1",
                "900.00", RECOGNIZED_AT);

        payout.put("_id", "payout-p1");
        payout.put("eventKey", "payout-debit:p1");
        payout.put("eventType", "PAYOUT_DEBIT");

        insertLedger(payout);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("100.00"), result.amount());
    }

    @Test
    void processesMoreThanTwoCompleteBatches() {

        List<Document> payments = new ArrayList<>();
        List<Document> entries = new ArrayList<>();

        for (int i = 0; i < 205; i++) {

            String id = String.format("payment-%03d", i);

            payments.add(payment(
                    id, "100.00", "10.00",
                    "0.00", "CAPTURED"));

            Document entry = recognition(
                    id,
                    "provider-1",
                    "90.00",
                    RECOGNIZED_AT);

            entry.put("sequenceNumber", (long) i + 1);

            entries.add(entry);
        }

        mongoTemplate.getCollection(paymentCollection())
                .insertMany(payments);

        mongoTemplate.getCollection(ledgerCollection())
                .insertMany(entries);

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(205L, result.recognizedPaymentCount());
        assertEquals(money("2050.00"), result.amount());
    }

    @Test
    void rejectsRecognitionWithoutMatchingPayment() {

        insertLedger(recognition(
                "missing-payment",
                "provider-1",
                "900.00",
                RECOGNIZED_AT));

        assertThrows(
                RuntimeException.class,
                () -> service.getRecognizedCommission(FROM, TO));
    }

    @Test
    void databasePreventsDuplicateRecognitionEventKeys() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "0.00",
                "CAPTURED", RECOGNIZED_AT);

        Document duplicate = recognition(
                "p1", "provider-2",
                "900.00", RECOGNIZED_AT);

        duplicate.put("_id", "duplicate-recognition");

        assertThrows(
                com.mongodb.MongoWriteException.class,
                () -> insertLedger(duplicate));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("100.00"), result.amount());
    }

    @Test
    void reportingDoesNotModifyFinancialRecords() {

        seed("p1", "provider-1",
                "1000.00", "100.00", "200.00",
                "PARTIALLY_REFUNDED", RECOGNIZED_AT);

        Document paymentBefore = mongoTemplate
                .getCollection(paymentCollection())
                .find(new Document("_id", "p1"))
                .first();

        Document ledgerBefore = mongoTemplate
                .getCollection(ledgerCollection())
                .find(new Document("_id", "recognition-p1"))
                .first();

        service.getRecognizedCommission(FROM, TO);

        Document paymentAfter = mongoTemplate
                .getCollection(paymentCollection())
                .find(new Document("_id", "p1"))
                .first();

        Document ledgerAfter = mongoTemplate
                .getCollection(ledgerCollection())
                .find(new Document("_id", "recognition-p1"))
                .first();

        assertNotNull(paymentBefore);
        assertNotNull(ledgerBefore);

        assertEquals(paymentBefore, paymentAfter);
        assertEquals(ledgerBefore, ledgerAfter);
    }

    private void seed(
            String id,
            String providerId,
            String amount,
            String commission,
            String refunded,
            String status,
            Instant recognizedAt) {

        insertPayment(payment(
                id, amount, commission, refunded, status));

        String originalEntitlement = money(amount)
                .subtract(money(commission))
                .toPlainString();

        insertLedger(recognition(
                id,
                providerId,
                originalEntitlement,
                recognizedAt));
    }

    private Document payment(
            String id,
            String amount,
            String commission,
            String refunded,
            String status) {

        return new Document("_id", id)
                .append("bookingId", "booking-" + id)
                .append("customerId", "customer-1")
                .append("currency", "LKR")
                .append("status", status)
                .append("amount", decimal(amount))
                .append("commissionAmount", decimal(commission))
                .append("commissionRate", decimal("10.00"))
                .append("refundedAmount", decimal(refunded))
                .append("createdAt", Date.from(FROM.minusSeconds(3600)))
                .append("updatedAt", Date.from(RECOGNIZED_AT))
                .append("paidAt", Date.from(FROM.minusSeconds(1800)));
    }

    private Document recognition(
            String paymentId,
            String providerId,
            String amount,
            Instant recognizedAt) {

        return new Document("_id", "recognition-" + paymentId)
                .append("eventKey", "earning-pending:" + paymentId)
                .append("paymentId", paymentId)
                .append("bookingId", "booking-" + paymentId)
                .append("providerId", providerId)
                .append("eventType", "EARNING_PENDING")
                .append("amount", decimal(amount))
                .append("currency", "LKR")
                .append("sequenceNumber", 1L)
                .append("createdAt", Date.from(recognizedAt));
    }

    private void insertPayment(Document document) {

        mongoTemplate.getCollection(paymentCollection())
                .insertOne(document);
    }

    private void insertLedger(Document document) {

        var collection = mongoTemplate.getCollection(ledgerCollection());

        Document scope = new Document(
                "providerId", document.getString("providerId"))
                .append("currency", document.getString("currency"));

        Document latest = collection.find(scope)
                .sort(new Document("sequenceNumber", -1))
                .first();

        long nextSequence = latest == null
                ? 1L
                : Math.incrementExact(
                        ((Number) latest.get("sequenceNumber")).longValue());

        document.put("sequenceNumber", nextSequence);

        collection.insertOne(document);
    }

    private String paymentCollection() {

        return mongoTemplate.getCollectionName(Payment.class);
    }

    private String ledgerCollection() {

        return mongoTemplate.getCollectionName(
                EarningsLedgerEntry.class);
    }

    private Decimal128 decimal(String value) {

        return new Decimal128(money(value));
    }

    private BigDecimal money(String value) {

        return new BigDecimal(value);
    }

    private static final String REPORTING_INDEX =
            "currency_1_eventType_1_createdAt_1_eventKey_1__id_1";

    @Test
    void verifiesCommissionReportingIndexMetadataAndIdempotency() {

        var collection = mongoTemplate.getCollection(ledgerCollection());

        List<Document> before =
                collection.listIndexes().into(new ArrayList<>());

        Document expectedKey = new Document("currency", 1)
                .append("eventType", 1)
                .append("createdAt", 1)
                .append("eventKey", 1)
                .append("_id", 1);

        Document actual = before.stream()
                .filter(index -> REPORTING_INDEX.equals(
                        index.getString("name")))
                .findFirst()
                .orElseThrow();

        Document actualKey = actual.get("key", Document.class);

        assertEquals(expectedKey, actualKey);

        assertEquals(
                new ArrayList<>(expectedKey.keySet()),
                new ArrayList<>(actualKey.keySet()));

        assertFalse(Boolean.TRUE.equals(actual.get("unique")));
        assertFalse(Boolean.TRUE.equals(actual.get("sparse")));
        assertFalse(Boolean.TRUE.equals(actual.get("hidden")));
        assertFalse(actual.containsKey("partialFilterExpression"));
        assertFalse(actual.containsKey("expireAfterSeconds"));
        assertFalse(actual.containsKey("collation"));

        new EarningsLedgerIndexInitializer(mongoTemplate)
                .initializeIndexes();

        List<Document> after =
                collection.listIndexes().into(new ArrayList<>());

        assertEquals(before.size(), after.size());
        assertTrue(after.containsAll(before));
    }

    @Test
    void rejectsIncompatibleCommissionIndexWithoutModification() {

        assertTrue(databaseName.startsWith(DATABASE_PREFIX));

        var collection = mongoTemplate.getCollection(ledgerCollection());

        collection.dropIndex(REPORTING_INDEX);

        collection.createIndex(
                new Document("currency", 1)
                        .append("createdAt", -1),
                new com.mongodb.client.model.IndexOptions()
                        .name(REPORTING_INDEX));

        List<Document> before =
                collection.listIndexes().into(new ArrayList<>());

        assertThrows(
                IllegalStateException.class,
                () -> new EarningsLedgerIndexInitializer(mongoTemplate)
                        .initializeIndexes());

        List<Document> after =
                collection.listIndexes().into(new ArrayList<>());

        assertEquals(before.size(), after.size());
        assertTrue(after.containsAll(before));
    }

}