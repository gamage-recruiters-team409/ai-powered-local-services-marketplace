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
    void categorySummariesGroupCapturedPaymentsWithDecimal128Precision() {

        seedCategoryPayment("payment-a", PaymentStatus.CAPTURED,
                "LKR", "12345.67", START, "category-002");

        seedCategoryPayment("payment-b", PaymentStatus.RELEASED,
                "LKR", "0.33", START, "category-002");

        seedCategoryPayment("payment-c", PaymentStatus.CAPTURED,
                "LKR", "500.25", START, "category-001");

        var result = service.getCategoryGrossPaymentSummaries(
                START, END);

        assertEquals(2, result.size());

        assertEquals("category-001", result.get(0).categoryId());
        assertEquals(1L, result.get(0).count());
        assertEquals(money("500.25"), result.get(0).volume());

        assertEquals("category-002", result.get(1).categoryId());
        assertEquals(2L, result.get(1).count());
        assertEquals(money("12346.00"), result.get(1).volume());

        assertTrue(result.stream().allMatch(
                summary -> "LKR".equals(summary.currency())));

        var gross = service.getGrossPaymentSummary(START, END);

        assertEquals(gross.count(), result.stream()
                .mapToLong(summary -> summary.count())
                .sum());

        assertEquals(gross.volume(), result.stream()
                .map(summary -> summary.volume())
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void categorySummariesCombineMissingAndNullLegacyCategories() {

        seedPayment("missing-category", PaymentStatus.CAPTURED,
                "LKR", "100.25", START, START);

        seedCategoryPayment("null-category", PaymentStatus.RELEASED,
                "LKR", "200.75", START, null);

        seedCategoryPayment("known-category", PaymentStatus.CAPTURED,
                "LKR", "400.00", START, "category-001");

        var result = service.getCategoryGrossPaymentSummaries(
                START, END);

        assertEquals(2, result.size());

        assertEquals("category-001", result.get(0).categoryId());
        assertEquals(1L, result.get(0).count());
        assertEquals(money("400.00"), result.get(0).volume());

        assertNull(result.get(1).categoryId());
        assertEquals(2L, result.get(1).count());
        assertEquals(money("301.00"), result.get(1).volume());

        var gross = service.getGrossPaymentSummary(START, END);

        assertEquals(3L, gross.count());
        assertEquals(money("701.00"), gross.volume());
    }

    @Test
    void categorySummariesIncludeOnlyVerifiedLkrCapturesWithinInterval() {

        List<PaymentStatus> capturedStatuses = List.of(
                PaymentStatus.CAPTURED,
                PaymentStatus.RELEASED,
                PaymentStatus.REFUND_PENDING,
                PaymentStatus.PARTIALLY_REFUNDED,
                PaymentStatus.REFUNDED);

        for (PaymentStatus status : capturedStatuses) {

            seedCategoryPayment(
                    "valid-" + status.name(),
                    status,
                    "LKR",
                    "100.00",
                    START,
                    "category-001");
        }

        seedCategoryPayment("last-millisecond",
                PaymentStatus.CAPTURED,
                "LKR", "50.00", END.minusMillis(1),
                "category-001");

        seedCategoryPayment("before", PaymentStatus.CAPTURED,
                "LKR", "900.00", START.minusMillis(1),
                "category-excluded");

        seedCategoryPayment("upper-boundary",
                PaymentStatus.CAPTURED,
                "LKR", "900.00", END, "category-excluded");

        seedCategoryPayment("foreign", PaymentStatus.CAPTURED,
                "USD", "900.00", START, "category-excluded");

        seedCategoryPayment("initiated", PaymentStatus.INITIATED,
                "LKR", "900.00", START, "category-excluded");

        seedCategoryPayment("authorized", PaymentStatus.AUTHORIZED,
                "LKR", "900.00", START, "category-excluded");

        seedCategoryPayment("failed", PaymentStatus.FAILED,
                "LKR", "900.00", START, "category-excluded");

        seedCategoryPayment("unpaid", PaymentStatus.CAPTURED,
                "LKR", "900.00", null, "category-excluded");

        var result = service.getCategoryGrossPaymentSummaries(
                START, END);

        assertEquals(1, result.size());
        assertEquals("category-001", result.get(0).categoryId());
        assertEquals(6L, result.get(0).count());
        assertEquals(money("550.00"), result.get(0).volume());
    }

    @Test
    void categorySummariesPreserveOriginalGrossVolumeAfterRefunds() {

        seedCategoryPayment("fully-refunded",
                PaymentStatus.REFUNDED,
                "LKR", "1000.00", START, "category-001");

        seedCategoryPayment("partially-refunded",
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "500.00", START, "category-001");

        var payments = template.getCollection(
                template.getCollectionName(Payment.class));

        payments.updateOne(
                new Document("_id", "fully-refunded"),
                new Document("$set",
                        new Document("refundedAmount",
                                decimal("1000.00"))));

        payments.updateOne(
                new Document("_id", "partially-refunded"),
                new Document("$set",
                        new Document("refundedAmount",
                                decimal("200.00"))));

        var result = service.getCategoryGrossPaymentSummaries(
                START, END);

        assertEquals(1, result.size());
        assertEquals(2L, result.get(0).count());
        assertEquals(money("1500.00"), result.get(0).volume());
    }

    @Test
    void categoryReportingReturnsEmptyResultsAndDoesNotModifyPayments() {

        assertTrue(service.getCategoryGrossPaymentSummaries(
                START, END).isEmpty());

        seedCategoryPayment("payment-a", PaymentStatus.CAPTURED,
                "LKR", "1000.00", START, "category-001");

        var payments = template.getCollection(
                template.getCollectionName(Payment.class));

        Document before = payments.find(
                new Document("_id", "payment-a")).first();

        assertNotNull(before);

        var result = service.getCategoryGrossPaymentSummaries(
                START, END);

        assertEquals(1, result.size());
        assertEquals(1L, payments.countDocuments());

        assertEquals(before, payments.find(
                new Document("_id", "payment-a")).first());
    }

    /**
     * Seeds a payment with an explicit historical category snapshot.
     */
    private void seedCategoryPayment(
            String id,
            PaymentStatus status,
            String currency,
            String amount,
            Instant paidAt,
            String categoryId) {

        seedPayment(id, status, currency, amount, START, paidAt);

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", id),
                        new Document("$set",
                                new Document("categoryId", categoryId)));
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

    @Test
    void categoryPerformanceAggregatesCapturedPayments() {

        seedPerformancePayment(
                "payment-a", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "5000.00", "0.00", "500.00",
                START);

        seedPerformancePayment(
                "payment-b", "category-a",
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "3000.00", "1000.00", "300.00",
                START.plusSeconds(1));

        seedPerformancePayment(
                "payment-c", "category-a",
                PaymentStatus.REFUNDED,
                "LKR", "2000.00", "2000.00", "200.00",
                START.plusSeconds(2));

        seedPerformancePayment(
                "payment-d", "category-b",
                PaymentStatus.RELEASED,
                "LKR", "4000.00", "0.00", "400.00",
                START.plusSeconds(3));

        var result = service.getCategoryFinancialPerformanceSummaries(
                START, END);

        assertEquals(2, result.size());

        var first = result.get(0);

        assertEquals("category-a", first.categoryId());
        assertEquals(3L, first.capturedPaymentCount());
        assertEquals(money("10000.00"), first.grossVolume());
        assertEquals(2L, first.refundedPaymentCount());
        assertEquals(money("3000.00"), first.refundVolume());
        assertEquals(money("7000.00"), first.netVolume());
        assertEquals(money("1000.00"), first.capturedCommission());
        assertEquals("LKR", first.currency());

        var second = result.get(1);

        assertEquals("category-b", second.categoryId());
        assertEquals(1L, second.capturedPaymentCount());
        assertEquals(money("4000.00"), second.grossVolume());
        assertEquals(0L, second.refundedPaymentCount());
        assertEquals(money("0.00"), second.refundVolume());
        assertEquals(money("4000.00"), second.netVolume());
        assertEquals(money("400.00"), second.capturedCommission());
    }

    @Test
    void categoryPerformanceAppliesCaptureWindowCurrencyAndStatus() {

        seedPerformancePayment(
                "included", "category-a",
                PaymentStatus.REFUND_PENDING,
                "LKR", "1000.00", "200.00", "100.00",
                START);

        seedPerformancePayment(
                "before-window", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "2000.00", "0.00", "200.00",
                START.minusSeconds(1));

        seedPerformancePayment(
                "end-boundary", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "3000.00", "0.00", "300.00",
                END);

        seedPerformancePayment(
                "foreign-currency", "category-a",
                PaymentStatus.CAPTURED,
                "USD", "4000.00", "0.00", "400.00",
                START);

        for (PaymentStatus status : List.of(
                PaymentStatus.INITIATED,
                PaymentStatus.AUTHORIZED,
                PaymentStatus.FAILED)) {

            seedPerformancePayment(
                    "excluded-" + status.name(),
                    "category-a", status,
                    "LKR", "5000.00", "0.00", "500.00",
                    START);
        }

        seedPerformancePayment(
                "missing-capture-time", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "6000.00", "0.00", "600.00",
                null);

        var result = service.getCategoryFinancialPerformanceSummaries(
                START, END);

        assertEquals(1, result.size());

        var summary = result.get(0);

        assertEquals(1L, summary.capturedPaymentCount());
        assertEquals(money("1000.00"), summary.grossVolume());
        assertEquals(1L, summary.refundedPaymentCount());
        assertEquals(money("200.00"), summary.refundVolume());
        assertEquals(money("800.00"), summary.netVolume());
        assertEquals(money("100.00"), summary.capturedCommission());
    }

    @Test
    void categoryPerformancePreservesLegacyCategoryGroup() {

        seedPerformancePayment(
                "known-category", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "1000.00", "0.00", "100.00",
                START);

        seedPerformancePayment(
                "null-category", null,
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "2000.00", "500.00", "200.00",
                START);

        seedPayment(
                "missing-category", PaymentStatus.CAPTURED,
                "LKR", "3000.00", START, START);

        var result = service.getCategoryFinancialPerformanceSummaries(
                START, END);

        assertEquals(2, result.size());
        assertEquals("category-a", result.get(0).categoryId());

        var legacy = result.get(1);

        assertNull(legacy.categoryId());
        assertEquals(2L, legacy.capturedPaymentCount());
        assertEquals(money("5000.00"), legacy.grossVolume());
        assertEquals(1L, legacy.refundedPaymentCount());
        assertEquals(money("500.00"), legacy.refundVolume());
        assertEquals(money("4500.00"), legacy.netVolume());
        assertEquals(money("200.00"), legacy.capturedCommission());
    }

    @Test
    void categoryPerformanceSupportsMissingLegacyRefundAmount() {

        seedPerformancePayment(
                "legacy-payment", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "1000.00", "0.00", "100.00",
                START);

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "legacy-payment"),
                        new Document("$unset",
                                new Document("refundedAmount", "")));

        var result = service.getCategoryFinancialPerformanceSummaries(
                START, END).get(0);

        assertEquals(0L, result.refundedPaymentCount());
        assertEquals(money("0.00"), result.refundVolume());
        assertEquals(money("1000.00"), result.netVolume());
    }

    @Test
    void categoryPerformanceReturnsEmptyResultsWithoutPayments() {

        assertTrue(service.getCategoryFinancialPerformanceSummaries(
                START, END).isEmpty());
    }

    @Test
    void categoryPerformanceDoesNotModifyPaymentRecords() {

        seedPerformancePayment(
                "payment-a", "category-a",
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "1000.00", "200.00", "100.00",
                START);

        var collection = template.getCollection(
                template.getCollectionName(Payment.class));

        Document before = collection.find().first();

        assertNotNull(before);

        service.getCategoryFinancialPerformanceSummaries(
                START, END);

        assertEquals(1L, collection.countDocuments());
        assertEquals(before, collection.find().first());
    }

    @Test
    void categoryGrossRejectsMixedValidAndInvalidAmounts() {
        seedPerformanceIntegrityFixtures();
        for (Object value : java.util.Arrays.asList(
                decimal("-1000.00"), decimal("0.00"), decimal("1.001"),
                "100.00", 100, 100.0, null, Decimal128.NaN,
                Decimal128.POSITIVE_INFINITY, Decimal128.NEGATIVE_INFINITY)) {
            updatePerformanceIntegrityField("amount", value);
            assertThrows(IllegalStateException.class,
                    () -> service.getCategoryGrossPaymentSummaries(START, END),
                    "Invalid amount: " + value);
        }
        template.getCollection(template.getCollectionName(Payment.class))
                .updateOne(new Document("_id", "invalid-payment"),
                        new Document("$unset", new Document("amount", "")));
        assertThrows(IllegalStateException.class,
                () -> service.getCategoryGrossPaymentSummaries(START, END));
        resetPerformanceIntegrityFixture();
        assertEquals(money("11000.00"), service.getCategoryGrossPaymentSummaries(START, END).get(0).volume());
    }

    @Test
    void refundLifecycleRejectsIncompatibleAmountsInBothReports() {
        seedPerformanceIntegrityFixtures();
        for (PaymentStatus status : List.of(PaymentStatus.REFUNDED, PaymentStatus.PARTIALLY_REFUNDED)) {
            updatePerformanceIntegrityField("status", status.name());
            for (Object value : java.util.Arrays.asList(null, decimal("0.00"),
                    decimal(status == PaymentStatus.REFUNDED ? "500.00" : "1000.00"))) {
                updatePerformanceIntegrityField("refundedAmount", value);
                assertInvalidCategoryPerformance();
                assertThrows(IllegalStateException.class,
                        () -> service.getCapturedFinancialSummary(START, END));
            }
            template.getCollection(template.getCollectionName(Payment.class))
                    .updateOne(new Document("_id", "invalid-payment"),
                            new Document("$unset", new Document("refundedAmount", "")));
            assertInvalidCategoryPerformance();
            assertThrows(IllegalStateException.class,
                    () -> service.getCapturedFinancialSummary(START, END));
            updatePerformanceIntegrityField("refundedAmount",
                    decimal(status == PaymentStatus.REFUNDED ? "1000.00" : "500.00"));
            assertEquals(2L, service.getCapturedFinancialSummary(START, END).capturedPaymentCount());
            assertEquals(2L, service.getCategoryFinancialPerformanceSummaries(START, END).get(0).capturedPaymentCount());
        }
    }

    @Test
    void refundPendingPreservesValidAndLegacyRefundAmounts() {
        seedPerformanceIntegrityFixtures();
        updatePerformanceIntegrityField("status", PaymentStatus.REFUND_PENDING.name());
        for (String amount : List.of("0.00", "250.00")) {
            updatePerformanceIntegrityField("refundedAmount", decimal(amount));
            assertEquals(money(amount), service.getCapturedFinancialSummary(START, END).refundVolume());
            assertEquals(money(amount), service.getCategoryFinancialPerformanceSummaries(START, END).get(0).refundVolume());
        }
    }

    @Test
    void categoryPerformanceRejectsMissingCommissionSnapshot() {

        seedPerformanceIntegrityFixtures();

        var collection = template.getCollection(
                template.getCollectionName(Payment.class));

        collection.updateOne(
                new Document("_id", "invalid-payment"),
                new Document("$unset",
                        new Document("commissionAmount", "")));

        assertInvalidCategoryPerformance();
    }

    @Test
    void categoryPerformanceRejectsMissingGrossAmount() {

        seedPerformanceIntegrityFixtures();

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "invalid-payment"),
                        new Document("$unset",
                                new Document("amount", "")));

        assertInvalidCategoryPerformance();
    }

    @Test
    void categoryPerformanceRejectsMalformedMonetaryTypes() {

        seedPerformanceIntegrityFixtures();

        for (String field : List.of(
                "amount", "commissionAmount", "refundedAmount")) {

            for (Object value : List.of(
                    "100.00", 100, 100.0)) {

                resetPerformanceIntegrityFixture();

                updatePerformanceIntegrityField(field, value);

                assertInvalidCategoryPerformance();
            }
        }
    }

    @Test
    void categoryPerformanceRejectsNegativeMonetaryValues() {

        seedPerformanceIntegrityFixtures();

        for (String field : List.of(
                "amount", "commissionAmount", "refundedAmount")) {

            resetPerformanceIntegrityFixture();

            updatePerformanceIntegrityField(
                    field, decimal("-1.00"));

            assertInvalidCategoryPerformance();
        }
    }

    @Test
    void categoryPerformanceRejectsExcessiveMonetaryPrecision() {

        seedPerformanceIntegrityFixtures();

        for (String field : List.of(
                "amount", "commissionAmount", "refundedAmount")) {

            resetPerformanceIntegrityFixture();

            updatePerformanceIntegrityField(
                    field, decimal("100.001"));

            assertInvalidCategoryPerformance();
        }
    }

    @Test
    void categoryPerformanceRejectsZeroGrossAmount() {

        seedPerformanceIntegrityFixtures();

        updatePerformanceIntegrityField(
                "amount", decimal("0.00"));

        assertInvalidCategoryPerformance();
    }

    @Test
    void categoryPerformanceRejectsRefundExceedingIndividualGross() {

        seedPerformanceIntegrityFixtures();

        updatePerformanceIntegrityField(
                "refundedAmount", decimal("1001.00"));

        assertInvalidCategoryPerformance();
    }

    @Test
    void categoryPerformanceRejectsCommissionExceedingIndividualGross() {

        seedPerformanceIntegrityFixtures();

        updatePerformanceIntegrityField(
                "commissionAmount", decimal("1001.00"));

        assertInvalidCategoryPerformance();
    }

    @Test
    void categoryPerformanceRejectsNonFiniteDecimalValues() {

        seedPerformanceIntegrityFixtures();

        for (String field : List.of(
                "amount", "commissionAmount", "refundedAmount")) {

            for (Decimal128 value : List.of(
                    Decimal128.NaN,
                    Decimal128.POSITIVE_INFINITY,
                    Decimal128.NEGATIVE_INFINITY)) {

                resetPerformanceIntegrityFixture();

                updatePerformanceIntegrityField(field, value);

                assertInvalidCategoryPerformance();
            }
        }
    }

    @Test
    void categoryPerformanceAcceptsNullLegacyRefundAmount() {

        seedPerformanceIntegrityFixtures();

        updatePerformanceIntegrityField(
                "refundedAmount", null);

        var result = service.getCategoryFinancialPerformanceSummaries(
                START, END).get(0);

        assertEquals(2L, result.capturedPaymentCount());
        assertEquals(0L, result.refundedPaymentCount());
        assertEquals(money("11000.00"), result.grossVolume());
        assertEquals(money("0.00"), result.refundVolume());
        assertEquals(money("11000.00"), result.netVolume());
        assertEquals(money("1100.00"), result.capturedCommission());
    }

    /**
     * Seeds a valid payment alongside a payment that will be
     * corrupted to verify individual record integrity checks.
     */
    private void seedPerformanceIntegrityFixtures() {

        seedPerformancePayment(
                "valid-payment", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "10000.00", "0.00", "1000.00",
                START);

        seedPerformancePayment(
                "invalid-payment", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "1000.00", "0.00", "100.00",
                START);
    }

    private void resetPerformanceIntegrityFixture() {

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "invalid-payment"),
                        new Document("$set",
                                new Document("amount",
                                        decimal("1000.00"))
                                        .append("commissionAmount",
                                                decimal("100.00"))
                                        .append("refundedAmount",
                                                decimal("0.00"))));
    }

    private void updatePerformanceIntegrityField(
            String field, Object value) {

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "invalid-payment"),
                        new Document("$set",
                                new Document(field, value)));
    }

    private void assertInvalidCategoryPerformance() {

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        START, END));

        assertEquals(
                "Invalid category payment financial snapshot",
                exception.getMessage());
    }

    @Test
    void capturedSummaryReturnsZeroForEmptyDatabase() {

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(0L, result.capturedPaymentCount());
        assertEquals(money("0.00"), result.grossVolume());
        assertEquals(money("0.00"), result.refundVolume());
        assertEquals(money("0.00"), result.netVolume());
        assertEquals(money("0.00"), result.capturedCommission());
        assertEquals("LKR", result.currency());
    }

    @Test
    void capturedSummaryAggregatesOriginalFinancialSnapshots() {

        seedPerformancePayment(
                "payment-a", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "12345.67", "0.00", "1234.57", START);

        seedPerformancePayment(
                "payment-b", "category-b",
                PaymentStatus.RELEASED,
                "LKR", "654.33", "0.00", "65.43", START);

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(2L, result.capturedPaymentCount());
        assertEquals(money("13000.00"), result.grossVolume());
        assertEquals(money("0.00"), result.refundVolume());
        assertEquals(money("13000.00"), result.netVolume());
        assertEquals(money("1300.00"), result.capturedCommission());
        assertEquals("LKR", result.currency());
    }

    @Test
    void capturedSummaryPreservesOriginalCommissionAfterRefunds() {

        seedPerformancePayment(
                "partial-refund", "category-a",
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "2000.00", "500.00", "200.00", START);

        seedPerformancePayment(
                "full-refund", "category-b",
                PaymentStatus.REFUNDED,
                "LKR", "1000.00", "1000.00", "100.00", START);

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(2L, result.capturedPaymentCount());
        assertEquals(money("3000.00"), result.grossVolume());
        assertEquals(money("1500.00"), result.refundVolume());
        assertEquals(money("1500.00"), result.netVolume());
        assertEquals(money("300.00"), result.capturedCommission());
    }

    @Test
    void capturedSummaryAppliesCaptureDateBoundaries() {

        seedPerformancePayment(
                "before", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "100.00", "0.00", "10.00",
                START.minusMillis(1));

        seedPerformancePayment(
                "at-start", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "200.00", "0.00", "20.00", START);

        seedPerformancePayment(
                "before-end", "category-a",
                PaymentStatus.RELEASED,
                "LKR", "300.00", "0.00", "30.00",
                END.minusMillis(1));

        seedPerformancePayment(
                "at-end", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "400.00", "0.00", "40.00", END);

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(2L, result.capturedPaymentCount());
        assertEquals(money("500.00"), result.grossVolume());
        assertEquals(money("50.00"), result.capturedCommission());
    }

    @Test
    void capturedSummaryExcludesUnverifiedAndForeignCurrencyPayments() {

        seedPerformancePayment(
                "included", "category-a",
                PaymentStatus.REFUND_PENDING,
                "LKR", "1000.00", "0.00", "100.00", START);

        seedPerformancePayment(
                "foreign", "category-a",
                PaymentStatus.CAPTURED,
                "USD", "2000.00", "0.00", "200.00", START);

        for (PaymentStatus status : List.of(
                PaymentStatus.INITIATED,
                PaymentStatus.AUTHORIZED,
                PaymentStatus.FAILED)) {

            seedPerformancePayment(
                    "excluded-" + status.name(), "category-a",
                    status,
                    "LKR", "3000.00", "0.00", "300.00", START);
        }

        seedPerformancePayment(
                "missing-paid-at", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "4000.00", "0.00", "400.00", null);

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(1L, result.capturedPaymentCount());
        assertEquals(money("1000.00"), result.grossVolume());
        assertEquals(money("100.00"), result.capturedCommission());
    }

    @Test
    void capturedSummaryIncludesLegacyPaymentsWithoutCategory() {

        seedPerformancePayment(
                "known-category", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "1000.00", "0.00", "100.00", START);

        seedPerformancePayment(
                "legacy-category", null,
                PaymentStatus.CAPTURED,
                "LKR", "500.00", "0.00", "50.00", START);

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(2L, result.capturedPaymentCount());
        assertEquals(money("1500.00"), result.grossVolume());
        assertEquals(money("150.00"), result.capturedCommission());
    }

    @Test
    void capturedSummaryRejectsMissingCommissionSnapshot() {

        seedPerformanceIntegrityFixtures();

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "invalid-payment"),
                        new Document("$unset",
                                new Document("commissionAmount", "")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCapturedFinancialSummary(START, END));
    }

    @Test
    void capturedSummaryRejectsInvalidIndividualFinancialSnapshots() {

        seedPerformanceIntegrityFixtures();

        updatePerformanceIntegrityField(
                "refundedAmount", decimal("1000.01"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCapturedFinancialSummary(START, END));

        resetPerformanceIntegrityFixture();

        updatePerformanceIntegrityField(
                "commissionAmount", decimal("1000.01"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCapturedFinancialSummary(START, END));

        resetPerformanceIntegrityFixture();

        updatePerformanceIntegrityField(
                "amount", decimal("-1000.00"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCapturedFinancialSummary(START, END));
    }

    @Test
    void capturedSummarySupportsMissingLegacyRefundAmount() {

        seedPerformancePayment(
                "legacy-refund", "category-a",
                PaymentStatus.CAPTURED,
                "LKR", "1000.00", "0.00", "100.00", START);

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", "legacy-refund"),
                        new Document("$unset",
                                new Document("refundedAmount", "")));

        var result = service.getCapturedFinancialSummary(START, END);

        assertEquals(1L, result.capturedPaymentCount());
        assertEquals(money("1000.00"), result.grossVolume());
        assertEquals(money("0.00"), result.refundVolume());
        assertEquals(money("1000.00"), result.netVolume());
        assertEquals(money("100.00"), result.capturedCommission());
    }

    @Test
    void capturedSummaryDoesNotModifyPaymentRecords() {

        seedPerformancePayment(
                "payment-a", "category-a",
                PaymentStatus.PARTIALLY_REFUNDED,
                "LKR", "1000.00", "250.00", "100.00", START);

        var collection = template.getCollection(
                template.getCollectionName(Payment.class));

        Document before = collection.find(
                new Document("_id", "payment-a")).first();

        assertNotNull(before);

        service.getCapturedFinancialSummary(START, END);

        Document after = collection.find(
                new Document("_id", "payment-a")).first();

        assertEquals(before, after);
        assertEquals(1L, collection.countDocuments());
    }


    private void seedPerformancePayment(
            String id,
            String categoryId,
            PaymentStatus status,
            String currency,
            String amount,
            String refundedAmount,
            String commissionAmount,
            Instant paidAt) {

        seedPayment(
                id, status, currency, amount,
                START, paidAt);

        template.getCollection(
                template.getCollectionName(Payment.class))
                .updateOne(
                        new Document("_id", id),
                        new Document("$set",
                                new Document("categoryId", categoryId)
                                        .append("refundedAmount",
                                                decimal(refundedAmount))
                                        .append("commissionAmount",
                                                decimal(commissionAmount))));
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