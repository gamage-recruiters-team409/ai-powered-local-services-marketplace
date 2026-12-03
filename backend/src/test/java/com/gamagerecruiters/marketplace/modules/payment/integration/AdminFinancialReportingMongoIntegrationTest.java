package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.bson.BsonType;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.PendingRefundSummary;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

/**
 * Verifies financial reporting queries against real local MongoDB.
 *
 * Each test uses a dedicated temporary database. No application
 * database, external payment gateway or financial transaction
 * service is accessed.
 */
@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPORTING_TESTS",
        matches = "(?i)true")
class AdminFinancialReportingMongoIntegrationTest {

    private static final String LOCAL_URI = "mongodb://127.0.0.1:27017"
            + "/?serverSelectionTimeoutMS=5000";

    private static final String DATABASE_PREFIX = "wp07_financial_reporting_";

    private static final Instant START = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant END = Instant.parse("2026-12-01T00:00:00Z");

    private static final ZoneId COLOMBO = ZoneId.of("Asia/Colombo");

    private MongoClient client;
    private String databaseName;
    private MongoTemplate template;
    private AdminFinancialReportingService service;

    @BeforeEach
    void setUp() {

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(LOCAL_URI);

        template = new MongoTemplate(
                new SimpleMongoClientDatabaseFactory(
                        client, databaseName));

        service = new AdminFinancialReportingService(template);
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
    void emptyDatabaseReturnsZeroFinancialSummaries() {

        assertEquals(
                new GrossPaymentSummary(
                        0L, money("0.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));

        assertEquals(
                new PendingRefundSummary(
                        0L, money("0.00"), "LKR"),
                service.getPendingRefundSummary());

        assertTrue(service.getRecentPaymentRecords(10).isEmpty());

        var distribution = service.getPaymentStatusDistribution();

        assertEquals(
                PaymentStatus.values().length,
                distribution.size());

        assertTrue(distribution.values().stream()
                .allMatch(count -> count == 0L));
    }

    @Test
    void grossSummaryPreservesDecimal128Precision() {

        seedPayment("payment-a", PaymentStatus.CAPTURED,
                "LKR", "12345.67", START, START);

        seedPayment("payment-b", PaymentStatus.RELEASED,
                "LKR", "0.33", START, START);

        assertEquals(
                new GrossPaymentSummary(
                        2L, money("12346.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));

        Document stored = template.getCollection(
                template.getCollectionName(Payment.class))
                .find(new Document("_id", "payment-a"))
                .first();

        assertNotNull(stored);

        assertEquals(
                BsonType.DECIMAL128,
                stored.toBsonDocument()
                        .get("amount").getBsonType());
    }

    @Test
    void grossSummaryIncludesAllCapturedLifecycleStatuses() {

        List<PaymentStatus> capturedStatuses = List.of(
                PaymentStatus.CAPTURED,
                PaymentStatus.RELEASED,
                PaymentStatus.REFUND_PENDING,
                PaymentStatus.PARTIALLY_REFUNDED,
                PaymentStatus.REFUNDED);

        for (PaymentStatus status : capturedStatuses) {

            seedPayment(
                    "payment-" + status.name(),
                    status,
                    "LKR",
                    "100.00",
                    START,
                    START);
        }

        assertEquals(
                new GrossPaymentSummary(
                        5L, money("500.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));
    }

    @Test
    void grossSummaryExcludesUncapturedAndForeignCurrencyRecords() {

        seedPayment("captured", PaymentStatus.CAPTURED,
                "LKR", "1000.00", START, START);

        seedPayment("initiated", PaymentStatus.INITIATED,
                "LKR", "2000.00", START, START);

        seedPayment("authorized", PaymentStatus.AUTHORIZED,
                "LKR", "3000.00", START, START);

        seedPayment("failed", PaymentStatus.FAILED,
                "LKR", "4000.00", START, START);

        seedPayment("foreign", PaymentStatus.CAPTURED,
                "USD", "5000.00", START, START);

        seedPayment("missing-paid-at", PaymentStatus.CAPTURED,
                "LKR", "6000.00", START, null);

        assertEquals(
                new GrossPaymentSummary(
                        1L, money("1000.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));
    }

    @Test
    void grossSummaryIncludesStartAndExcludesEndBoundary() {

        seedPayment("before", PaymentStatus.CAPTURED,
                "LKR", "100.00", START,
                START.minusMillis(1));

        seedPayment("lower", PaymentStatus.CAPTURED,
                "LKR", "200.00", START, START);

        seedPayment("inside", PaymentStatus.CAPTURED,
                "LKR", "300.00", START,
                END.minusMillis(1));

        seedPayment("upper", PaymentStatus.CAPTURED,
                "LKR", "400.00", START, END);

        assertEquals(
                new GrossPaymentSummary(
                        2L, money("500.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));
    }

    @Test
    void completedRefundsDoNotReduceGrossCapturedVolume() {

        seedPayment("refunded", PaymentStatus.REFUNDED,
                "LKR", "1000.00", START, START);

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "refunded"),
                        new Document("$set",
                                new Document("refundedAmount",
                                        decimal("1000.00"))));

        assertEquals(
                new GrossPaymentSummary(
                        1L, money("1000.00"), "LKR"),
                service.getGrossPaymentSummary(START, END));
    }

    @Test
    void dailySummaryGroupsCapturesUsingColomboTimezone() {

        LocalDate firstDay = LocalDate.of(2026, 11, 30);
        LocalDate secondDay = firstDay.plusDays(1);
        LocalDate thirdDay = firstDay.plusDays(2);

        Instant firstBoundary = firstDay.atStartOfDay(COLOMBO).toInstant();

        Instant secondBoundary = secondDay.atStartOfDay(COLOMBO).toInstant();

        seedPayment("before", PaymentStatus.CAPTURED,
                "LKR", "900.00", START,
                firstBoundary.minusMillis(1));

        seedPayment("first-a", PaymentStatus.CAPTURED,
                "LKR", "100.25", START, firstBoundary);

        seedPayment("first-b", PaymentStatus.RELEASED,
                "LKR", "200.75", START,
                secondBoundary.minusMillis(1));

        seedPayment("second", PaymentStatus.CAPTURED,
                "LKR", "400.00", START, secondBoundary);

        var result = service.getDailyPaymentSummaries(
                firstDay, thirdDay.plusDays(1), COLOMBO);

        assertEquals(
                List.of(firstDay, secondDay, thirdDay),
                List.copyOf(result.keySet()));

        assertEquals(
                new GrossPaymentSummary(
                        2L, money("301.00"), "LKR"),
                result.get(firstDay));

        assertEquals(
                new GrossPaymentSummary(
                        1L, money("400.00"), "LKR"),
                result.get(secondDay));

        assertEquals(
                new GrossPaymentSummary(
                        0L, money("0.00"), "LKR"),
                result.get(thirdDay));
    }

    @Test
    void dailySummarySupportsNinetyDayReportingWindow() {

        LocalDate from = LocalDate.of(2026, 9, 1);
        LocalDate to = from.plusDays(90);

        var result = service.getDailyPaymentSummaries(
                from, to, COLOMBO);

        assertEquals(90, result.size());

        assertEquals(
                from,
                result.keySet().iterator().next());

        assertTrue(result.containsKey(to.minusDays(1)));
        assertFalse(result.containsKey(to));

        assertTrue(result.values().stream().allMatch(
                summary -> summary.count() == 0L
                        && summary.volume().signum() == 0));
    }

    @Test
    void pendingRefundSummaryIncludesOnlyUnresolvedLkrOperations() {

        seedRefund("refund-a", RefundStatus.PENDING,
                "LKR", "100.25");

        seedRefund("refund-b", RefundStatus.PROCESSING,
                "LKR", "200.50");

        seedRefund("refund-c",
                RefundStatus.REQUIRES_RECONCILIATION,
                "LKR", "300.25");

        seedRefund("refund-d", RefundStatus.SUCCEEDED,
                "LKR", "400.00");

        seedRefund("refund-e", RefundStatus.FAILED,
                "LKR", "500.00");

        seedRefund("refund-f", RefundStatus.PENDING,
                "USD", "600.00");

        assertEquals(
                new PendingRefundSummary(
                        3L, money("601.00"), "LKR"),
                service.getPendingRefundSummary());
    }

    @Test
    void statusDistributionCountsActualPersistedRecords() {

        for (PaymentStatus status : PaymentStatus.values()) {

            seedPayment(
                    "payment-" + status.name(),
                    status,
                    "LKR",
                    "100.00",
                    START,
                    START);
        }

        seedPayment("additional-captured",
                PaymentStatus.CAPTURED,
                "LKR", "200.00", START, START);

        var distribution = service.getPaymentStatusDistribution();

        assertEquals(
                PaymentStatus.values().length,
                distribution.size());

        for (PaymentStatus status : PaymentStatus.values()) {

            long expected = status == PaymentStatus.CAPTURED
                    ? 2L
                    : 1L;

            assertEquals(
                    expected,
                    distribution.get(status.name()).longValue());
        }
    }

    @Test
    void recentPaymentRecordsApplyCurrencySortingAndLimit() {

        seedPayment("payment-old", PaymentStatus.CAPTURED,
                "LKR", "100.00", START, START);

        seedPayment("payment-a", PaymentStatus.INITIATED,
                "LKR", "200.00", START.plusSeconds(10), null);

        seedPayment("payment-b", PaymentStatus.CAPTURED,
                "LKR", "300.00", START.plusSeconds(10), START);

        seedPayment("payment-foreign", PaymentStatus.CAPTURED,
                "USD", "400.00", START.plusSeconds(20), START);

        var result = service.getRecentPaymentRecords(2);

        assertEquals(
                List.of("payment-b", "payment-a"),
                result.stream().map(Payment::getId).toList());

        assertEquals(
                money("300.00"),
                result.get(0).getAmount());

        assertEquals(
                PaymentStatus.INITIATED,
                result.get(1).getStatus());
    }

    @Test
    void reportingQueriesDoNotModifyFinancialRecords() {

        seedPayment("payment-a", PaymentStatus.CAPTURED,
                "LKR", "1000.00", START, START);

        seedRefund("refund-a", RefundStatus.PENDING,
                "LKR", "100.00");

        var payments = template.getCollection(
                template.getCollectionName(Payment.class));

        var refunds = template.getCollection(
                template.getCollectionName(RefundOperation.class));

        Document paymentBefore = payments.find().first();
        Document refundBefore = refunds.find().first();

        service.getGrossPaymentSummary(START, END);
        service.getPaymentStatusDistribution();
        service.getPendingRefundSummary();
        service.getRecentPaymentRecords(10);

        service.getDailyPaymentSummaries(
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 12, 1),
                COLOMBO);

        assertEquals(1L, payments.countDocuments());
        assertEquals(1L, refunds.countDocuments());

        assertEquals(paymentBefore, payments.find().first());
        assertEquals(refundBefore, refunds.find().first());
    }

    /**
     * Seeds BSON payment fixtures directly to verify reporting
     * independently of payment lifecycle services.
     */
    private void seedPayment(
            String id,
            PaymentStatus status,
            String currency,
            String amount,
            Instant createdAt,
            Instant paidAt) {

        Document document = new Document("_id", id)
                .append("bookingId", "booking-" + id)
                .append("customerId", "customer-test")
                .append("status", status.name())
                .append("currency", currency)
                .append("amount", decimal(amount))
                .append("refundedAmount", decimal("0.00"))
                .append("commissionAmount", decimal("0.00"))
                .append("createdAt", Date.from(createdAt))
                .append("updatedAt", Date.from(createdAt));

        if (paidAt != null) {
            document.append("paidAt", Date.from(paidAt));
        }

        template.getCollection(
                template.getCollectionName(Payment.class))
                .insertOne(document);
    }

    /**
     * Seeds refund reporting fixtures without executing refunds.
     */
    private void seedRefund(
            String id,
            RefundStatus status,
            String currency,
            String amount) {

        Document document = new Document("_id", id)
                .append("idempotencyKey", "key-" + id)
                .append("paymentId", "payment-" + id)
                .append("bookingId", "booking-" + id)
                .append("status", status.name())
                .append("currency", currency)
                .append("amount", decimal(amount))
                .append("createdAt", Date.from(START))
                .append("updatedAt", Date.from(START));

        template.getCollection(
                template.getCollectionName(RefundOperation.class))
                .insertOne(document);
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }

    private static Decimal128 decimal(String value) {
        return new Decimal128(money(value));
    }
}