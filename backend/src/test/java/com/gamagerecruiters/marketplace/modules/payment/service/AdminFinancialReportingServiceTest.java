package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;

class AdminFinancialReportingServiceTest {

    private MongoTemplate mongoTemplate;
    private AdminFinancialReportingService service;

    @BeforeEach
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);

        when(mongoTemplate.getCollectionName(Payment.class))
                .thenReturn("payments");

        service = new AdminFinancialReportingService(mongoTemplate);
    }

    private void mockAggregationResults(List<Document> documents) {

        AggregationResults<Document> results = new AggregationResults<>(documents, new Document());

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq("payments"),
                eq(Document.class)))
                .thenReturn(results);
    }

    @Test
    void shouldReturnActualPaymentStatusCounts() {

        mockAggregationResults(List.of(
                new Document("_id", "CAPTURED").append("count", 12),
                new Document("_id", "FAILED").append("count", 3L),
                new Document("_id", "REFUNDED").append("count", 2)));

        Map<String, Long> result = service.getPaymentStatusDistribution();

        assertEquals(12L, result.get("CAPTURED"));
        assertEquals(3L, result.get("FAILED"));
        assertEquals(2L, result.get("REFUNDED"));
        assertEquals(0L, result.get("INITIATED"));

        assertEquals(PaymentStatus.values().length, result.size());
    }

    @Test
    void shouldReturnZeroForAllStatusesWhenNoPaymentsExist() {

        mockAggregationResults(List.of());

        Map<String, Long> result = service.getPaymentStatusDistribution();

        for (PaymentStatus status : PaymentStatus.values()) {
            assertEquals(0L, result.get(status.name()));
        }

        assertEquals(PaymentStatus.values().length, result.size());
    }

    @Test
    void shouldRejectUnknownPaymentStatus() {

        mockAggregationResults(List.of(
                new Document("_id", "UNKNOWN").append("count", 1)));

        assertThrows(
                IllegalStateException.class,
                service::getPaymentStatusDistribution);
    }

    @Test
    void shouldRejectMissingPaymentStatus() {

        mockAggregationResults(List.of(
                new Document("_id", null).append("count", 1)));

        assertThrows(
                IllegalStateException.class,
                service::getPaymentStatusDistribution);
    }

    @Test
    void shouldRejectInvalidCount() {

        mockAggregationResults(List.of(
                new Document("_id", "CAPTURED")
                        .append("count", "invalid")));

        assertThrows(
                IllegalStateException.class,
                service::getPaymentStatusDistribution);
    }

    @Test
    void shouldRejectNegativeCount() {

        mockAggregationResults(List.of(
                new Document("_id", "CAPTURED").append("count", -1)));

        assertThrows(
                IllegalStateException.class,
                service::getPaymentStatusDistribution);
    }

    @Test
    void shouldReturnUnmodifiableDistribution() {

        mockAggregationResults(List.of());

        Map<String, Long> result = service.getPaymentStatusDistribution();

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.put("CAPTURED", 100L));
    }

    @Test
    void shouldUseDatabaseAggregation() {

        mockAggregationResults(List.of());

        service.getPaymentStatusDistribution();

        verify(mongoTemplate).aggregate(
                any(Aggregation.class),
                eq("payments"),
                eq(Document.class));
    }

    @Test
    void shouldRejectMissingMongoTemplate() {

        assertThrows(
                NullPointerException.class,
                () -> new AdminFinancialReportingService(null));
    }

private static final Instant REPORT_FROM =
            Instant.parse("2026-11-30T00:00:00Z");

    private static final Instant REPORT_TO =
            Instant.parse("2026-12-01T00:00:00Z");

    private void mockGrossAggregationResults(
            List<Document> documents) {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenReturn(new AggregationResults<>(
                        documents, new Document()));
    }

@Test
    void shouldReturnRecentPaymentRecords() {

        Payment first = org.mockito.Mockito.mock(Payment.class);
        Payment second = org.mockito.Mockito.mock(Payment.class);

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(List.of(first, second));

        assertEquals(
                List.of(first, second),
                service.getRecentPaymentRecords(10));
    }

    @Test
    void shouldUseCurrencyFilterAndDeterministicSorting() {

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(List.of());

        service.getRecentPaymentRecords(10);

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(Payment.class));

        Query query = captor.getValue();

        assertEquals(
                new Document("currency", "LKR"),
                query.getQueryObject());

        assertEquals(
                new Document("createdAt", -1)
                        .append("id", -1),
                query.getSortObject());

        assertEquals(
                List.of("createdAt", "id"),
                new java.util.ArrayList<>(
                        query.getSortObject().keySet()));

        assertEquals(10, query.getLimit());
    }

    @Test
    void shouldReturnEmptyRecentPaymentRecords() {

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(List.of());

        assertEquals(
                List.of(),
                service.getRecentPaymentRecords(10));
    }

    @Test
    void shouldRejectInvalidRecentPaymentLimits() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getRecentPaymentRecords(0));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getRecentPaymentRecords(-1));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getRecentPaymentRecords(101));

        org.mockito.Mockito.verifyNoInteractions(mongoTemplate);
    }

    @Test
    void shouldAcceptRecentPaymentLimitBoundaries() {

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(List.of());

        service.getRecentPaymentRecords(1);
        service.getRecentPaymentRecords(100);

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate, org.mockito.Mockito.times(2))
                .find(captor.capture(), eq(Payment.class));

        assertEquals(
                1, captor.getAllValues().get(0).getLimit());

        assertEquals(
                100, captor.getAllValues().get(1).getLimit());
    }

    @Test
    void shouldReturnImmutableRecentPaymentRecords() {

        Payment payment = org.mockito.Mockito.mock(Payment.class);

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenReturn(List.of(payment));

        var result = service.getRecentPaymentRecords(10);

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.add(payment));
    }

    @Test
    void shouldPropagateRecentPaymentDatabaseFailure() {

        when(mongoTemplate.find(
                any(Query.class), eq(Payment.class)))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.getRecentPaymentRecords(10));
    }

    @Test
    void shouldReturnGrossPaymentSummary() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", 5)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("25000.75")))));

        var result = service.getGrossPaymentSummary(
                REPORT_FROM, REPORT_TO);

        assertEquals(5L, result.count());
        assertEquals(new BigDecimal("25000.75"), result.volume());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldReturnEmptyGrossPaymentSummary() {

        mockGrossAggregationResults(List.of());

        var result = service.getGrossPaymentSummary(
                REPORT_FROM, REPORT_TO);

        assertEquals(0L, result.count());
        assertEquals(new BigDecimal("0.00"), result.volume());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldSupportLongGrossPaymentCount() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", 3000000000L)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("3000000000.00")))));

        var result = service.getGrossPaymentSummary(
                REPORT_FROM, REPORT_TO);

        assertEquals(3000000000L, result.count());
    }

    @Test
    void shouldRejectInvalidGrossPaymentCountType() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", "5")
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("5000.00")))));

        assertThrows(
                IllegalStateException.class,
                () -> service.getGrossPaymentSummary(
                        REPORT_FROM, REPORT_TO));
    }

    @Test
    void shouldRejectNonPositiveGrossPaymentCount() {

        for (long count : List.of(0L, -1L)) {

            mockGrossAggregationResults(List.of(
                    new Document("paymentCount", count)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal("5000.00")))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getGrossPaymentSummary(
                            REPORT_FROM, REPORT_TO));
        }
    }

    @Test
    void shouldRejectInvalidGrossPaymentVolumeType() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", 5)
                        .append("totalAmount", "5000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getGrossPaymentSummary(
                        REPORT_FROM, REPORT_TO));
    }

    @Test
    void shouldRejectInvalidGrossPaymentVolume() {

        for (String amount : List.of(
                "0.00", "-100.00", "100.123")) {

            mockGrossAggregationResults(List.of(
                    new Document("paymentCount", 1)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal(amount)))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getGrossPaymentSummary(
                            REPORT_FROM, REPORT_TO));
        }
    }

    @Test
    void shouldRejectInvalidGrossPaymentSummaryDates() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getGrossPaymentSummary(
                        REPORT_FROM, REPORT_FROM));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getGrossPaymentSummary(
                        REPORT_TO, REPORT_FROM));

        assertThrows(
                NullPointerException.class,
                () -> service.getGrossPaymentSummary(
                        null, REPORT_TO));

        assertThrows(
                NullPointerException.class,
                () -> service.getGrossPaymentSummary(
                        REPORT_FROM, null));
    }

    @Test
    void shouldNormalizeGrossPaymentSummaryVolume() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", 1)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("5000.0000")))));

        var result = service.getGrossPaymentSummary(
                REPORT_FROM, REPORT_TO);

        assertEquals(new BigDecimal("5000.00"), result.volume());
    }

    @Test
    void shouldAggregateVerifiedCapturesWithCountAndVolume() {

        mockGrossAggregationResults(List.of());

        service.getGrossPaymentSummary(
                REPORT_FROM, REPORT_TO);

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$gte", REPORT_FROM)
                        .append("$lt", REPORT_TO),
                match.get("paidAt"));

        assertEquals(
                new Document("$in", List.of(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertEquals(
                new Document("$sum", 1),
                group.get("paymentCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("totalAmount"));
    }

    private Document categorySummaryRow(
            String categoryId, long count, String amount) {

        return new Document("_id", categoryId)
                .append("paymentCount", count)
                .append("invalidPaymentCount", 0L)
                .append("totalAmount",
                        new Decimal128(new BigDecimal(amount)));
    }

    @Test
    void shouldRejectInvalidCategoryGrossIntegrityCount() {
        for (Object count : java.util.Arrays.asList(1L, -1L, "0", null)) {
            Document row = categorySummaryRow("category-a", 2L, "9000.00");
            row.put("invalidPaymentCount", count);
            mockGrossAggregationResults(List.of(row));
            assertThrows(IllegalStateException.class,
                    () -> service.getCategoryGrossPaymentSummaries(REPORT_FROM, REPORT_TO));
        }
        Document row = categorySummaryRow("category-a", 2L, "9000.00");
        row.remove("invalidPaymentCount");
        mockGrossAggregationResults(List.of(row));
        assertThrows(IllegalStateException.class,
                () -> service.getCategoryGrossPaymentSummaries(REPORT_FROM, REPORT_TO));
    }

    @Test
    void shouldReturnOrderedCategoryGrossPaymentSummaries() {

        mockGrossAggregationResults(List.of(
                categorySummaryRow("category-002", 3L, "7500.75"),
                categorySummaryRow(null, 1L, "1000.00"),
                categorySummaryRow("category-001", 2L, "5000.0000")));

        var result = service.getCategoryGrossPaymentSummaries(
                REPORT_FROM, REPORT_TO);

        assertEquals(3, result.size());

        assertEquals("category-001", result.get(0).categoryId());
        assertEquals(2L, result.get(0).count());
        assertEquals(
                new BigDecimal("5000.00"), result.get(0).volume());

        assertEquals("category-002", result.get(1).categoryId());
        assertEquals(3L, result.get(1).count());
        assertEquals(
                new BigDecimal("7500.75"), result.get(1).volume());

        assertNull(result.get(2).categoryId());
        assertEquals(1L, result.get(2).count());
        assertEquals(
                new BigDecimal("1000.00"), result.get(2).volume());

        assertTrue(result.stream().allMatch(
                summary -> "LKR".equals(summary.currency())));

        assertEquals(6L, result.stream()
                .mapToLong(summary -> summary.count())
                .sum());

        assertEquals(
                new BigDecimal("13500.75"),
                result.stream()
                        .map(summary -> summary.volume())
                        .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void shouldReturnEmptyCategoryGrossPaymentSummaries() {

        mockGrossAggregationResults(List.of());

        assertTrue(service.getCategoryGrossPaymentSummaries(
                REPORT_FROM, REPORT_TO).isEmpty());
    }

    @Test
    void shouldPreserveMissingLegacyCategoryInAggregation() {

        mockGrossAggregationResults(List.of(
                new Document("paymentCount", 2L)
                        .append("invalidPaymentCount", 0L)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("2000.00")))));

        var result = service.getCategoryGrossPaymentSummaries(
                REPORT_FROM, REPORT_TO);

        assertEquals(1, result.size());
        assertNull(result.get(0).categoryId());
        assertEquals(2L, result.get(0).count());
        assertEquals(
                new BigDecimal("2000.00"), result.get(0).volume());
    }

    @Test
    void shouldRejectInvalidCategoryReportingIntervals() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, REPORT_FROM));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_TO, REPORT_FROM));

        assertThrows(
                NullPointerException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        null, REPORT_TO));

        assertThrows(
                NullPointerException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, null));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void shouldRejectInvalidHistoricalCategoryIds() {

        for (Object categoryId : List.of("", " ", 123)) {

            mockGrossAggregationResults(List.of(
                    new Document("_id", categoryId)
                            .append("paymentCount", 1L)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal("1000.00")))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryGrossPaymentSummaries(
                            REPORT_FROM, REPORT_TO));
        }
    }

    @Test
    void shouldRejectDuplicateCategoryReportingGroups() {

        mockGrossAggregationResults(List.of(
                categorySummaryRow("category-001", 1L, "1000.00"),
                categorySummaryRow("category-001", 2L, "2000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, REPORT_TO));

        mockGrossAggregationResults(List.of(
                categorySummaryRow(null, 1L, "1000.00"),
                categorySummaryRow(null, 2L, "2000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, REPORT_TO));
    }

    @Test
    void shouldRejectInvalidCategoryPaymentCounts() {

        for (Object count : List.of(0L, -1L, "1", 1.5)) {

            mockGrossAggregationResults(List.of(
                    new Document("_id", "category-001")
                            .append("paymentCount", count)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal("1000.00")))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryGrossPaymentSummaries(
                            REPORT_FROM, REPORT_TO));
        }
    }

    @Test
    void shouldRejectInvalidCategoryGrossPaymentVolumes() {

        for (String amount : List.of(
                "0.00", "-100.00", "100.123")) {

            mockGrossAggregationResults(List.of(
                    categorySummaryRow("category-001", 1L, amount)));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryGrossPaymentSummaries(
                            REPORT_FROM, REPORT_TO));
        }

        mockGrossAggregationResults(List.of(
                new Document("_id", "category-001")
                        .append("paymentCount", 1L)
                        .append("totalAmount", "1000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, REPORT_TO));
    }

    @Test
    void shouldReturnImmutableCategoryGrossPaymentSummaries() {

        mockGrossAggregationResults(List.of(
                categorySummaryRow("category-001", 1L, "1000.00")));

        var result = service.getCategoryGrossPaymentSummaries(
                REPORT_FROM, REPORT_TO);

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.remove(0));
    }

    @Test
    void shouldAggregateVerifiedLkrCapturesByHistoricalCategory() {

        mockGrossAggregationResults(List.of());

        service.getCategoryGrossPaymentSummaries(
                REPORT_FROM, REPORT_TO);

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$gte", REPORT_FROM)
                        .append("$lt", REPORT_TO),
                match.get("paidAt"));

        assertEquals(
                new Document("$in", List.of(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertEquals("$categoryId", group.get("_id"));

        assertEquals(
                new Document("$sum", 1),
                group.get("paymentCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("totalAmount"));
    }

    @Test
    void shouldPropagateCategoryReportingDatabaseFailure() {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.getCategoryGrossPaymentSummaries(
                        REPORT_FROM, REPORT_TO));
    }

    private Document dailySummaryRow(
            String date, long count, String amount) {

        return new Document("_id", date)
                .append("paymentCount", count)
                .append("totalAmount",
                        new Decimal128(new BigDecimal(amount)));
    }

    @Test
    void shouldReturnOptimizedDailyPaymentSummaries() {

        mockGrossAggregationResults(List.of(
                dailySummaryRow("2026-11-30", 3L, "7500.75"),
                dailySummaryRow("2026-11-28", 2L, "5000.00")));

        LocalDate from = LocalDate.parse("2026-11-28");

        var result = service.getDailyPaymentSummaries(
                from,
                from.plusDays(3),
                ZoneId.of("Asia/Colombo"));

        assertEquals(
                List.of(from, from.plusDays(1), from.plusDays(2)),
                new java.util.ArrayList<>(result.keySet()));

        assertEquals(2L, result.get(from).count());
        assertEquals(
                new BigDecimal("5000.00"),
                result.get(from).volume());

        assertEquals(0L, result.get(from.plusDays(1)).count());
        assertEquals(
                new BigDecimal("0.00"),
                result.get(from.plusDays(1)).volume());

        assertEquals(3L, result.get(from.plusDays(2)).count());
        assertEquals(
                new BigDecimal("7500.75"),
                result.get(from.plusDays(2)).volume());

        assertTrue(result.values().stream()
                .allMatch(summary -> "LKR".equals(summary.currency())));
    }

    @Test
    void shouldSupportRequiredDailyReportingWindows() {

        mockGrossAggregationResults(List.of());

        LocalDate to = LocalDate.parse("2026-12-01");

        for (int days : List.of(7, 30, 90)) {

            var result = service.getDailyPaymentSummaries(
                    to.minusDays(days),
                    to,
                    ZoneId.of("Asia/Colombo"));

            assertEquals(days, result.size());

            assertTrue(result.values().stream()
                    .allMatch(summary ->
                            summary.count() == 0L
                            && new BigDecimal("0.00")
                                    .equals(summary.volume())));
        }

        verify(mongoTemplate, org.mockito.Mockito.times(3))
                .aggregate(
                        any(Aggregation.class),
                        eq(Payment.class),
                        eq(Document.class));
    }

    @Test
    void shouldUseSingleDailyAggregationWithTimezone() {

        mockGrossAggregationResults(List.of());

        service.getDailyPaymentSummaries(
                LocalDate.parse("2026-11-30"),
                LocalDate.parse("2026-12-01"),
                ZoneId.of("Asia/Colombo"));

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$gte",
                        Instant.parse("2026-11-29T18:30:00Z"))
                        .append("$lt",
                                Instant.parse("2026-11-30T18:30:00Z")),
                match.get("paidAt"));

        assertEquals(
                new Document("$in", List.of(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertEquals(
                new Document("$dateToString",
                        new Document("format", "%Y-%m-%d")
                                .append("date", "$paidAt")
                                .append("timezone", "Asia/Colombo")),
                group.get("_id"));

        assertEquals(
                new Document("$sum", 1),
                group.get("paymentCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("totalAmount"));
    }

    @Test
    void shouldRejectInvalidOptimizedDailyIntervals() {

        LocalDate date = LocalDate.parse("2026-11-30");
        ZoneId zone = ZoneId.of("Asia/Colombo");

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getDailyPaymentSummaries(
                        date, date, zone));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getDailyPaymentSummaries(
                        date, date.minusDays(1), zone));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getDailyPaymentSummaries(
                        date, date.plusDays(91), zone));

        org.mockito.Mockito.verifyNoInteractions(mongoTemplate);
    }

    @Test
    void shouldRejectMissingOptimizedDailyArguments() {

        LocalDate date = LocalDate.parse("2026-11-30");
        ZoneId zone = ZoneId.of("Asia/Colombo");

        assertThrows(
                NullPointerException.class,
                () -> service.getDailyPaymentSummaries(
                        null, date, zone));

        assertThrows(
                NullPointerException.class,
                () -> service.getDailyPaymentSummaries(
                        date, null, zone));

        assertThrows(
                NullPointerException.class,
                () -> service.getDailyPaymentSummaries(
                        date, date.plusDays(1), null));
    }

    @Test
    void shouldRejectUnexpectedDailySummaryDate() {

        mockGrossAggregationResults(List.of(
                dailySummaryRow("2026-11-29", 1L, "1000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getDailyPaymentSummaries(
                        LocalDate.parse("2026-11-30"),
                        LocalDate.parse("2026-12-01"),
                        ZoneId.of("Asia/Colombo")));
    }

    @Test
    void shouldRejectDuplicateDailySummaryDates() {

        mockGrossAggregationResults(List.of(
                dailySummaryRow("2026-11-30", 1L, "1000.00"),
                dailySummaryRow("2026-11-30", 2L, "2000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getDailyPaymentSummaries(
                        LocalDate.parse("2026-11-30"),
                        LocalDate.parse("2026-12-01"),
                        ZoneId.of("Asia/Colombo")));
    }

    @Test
    void shouldRejectMalformedDailySummaryDate() {

        mockGrossAggregationResults(List.of(
                dailySummaryRow("invalid-date", 1L, "1000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getDailyPaymentSummaries(
                        LocalDate.parse("2026-11-30"),
                        LocalDate.parse("2026-12-01"),
                        ZoneId.of("Asia/Colombo")));
    }

    @Test
    void shouldRejectInvalidDailySummaryCounts() {

        for (long count : List.of(0L, -1L)) {

            mockGrossAggregationResults(List.of(
                    dailySummaryRow(
                            "2026-11-30", count, "1000.00")));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getDailyPaymentSummaries(
                            LocalDate.parse("2026-11-30"),
                            LocalDate.parse("2026-12-01"),
                            ZoneId.of("Asia/Colombo")));
        }
    }

    @Test
    void shouldRejectInvalidDailySummaryVolumes() {

        for (String amount : List.of(
                "0.00", "-100.00", "100.123")) {

            mockGrossAggregationResults(List.of(
                    dailySummaryRow(
                            "2026-11-30", 1L, amount)));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getDailyPaymentSummaries(
                            LocalDate.parse("2026-11-30"),
                            LocalDate.parse("2026-12-01"),
                            ZoneId.of("Asia/Colombo")));
        }
    }

    @Test
    void shouldReturnImmutableOptimizedDailySummaries() {

        mockGrossAggregationResults(List.of());

        LocalDate date = LocalDate.parse("2026-11-30");

        var result = service.getDailyPaymentSummaries(
                date,
                date.plusDays(1),
                ZoneId.of("Asia/Colombo"));

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.remove(date));
    }

    @Test
    void shouldPropagateOptimizedDailyDatabaseFailure() {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.getDailyPaymentSummaries(
                        LocalDate.parse("2026-11-30"),
                        LocalDate.parse("2026-12-01"),
                        ZoneId.of("Asia/Colombo")));
    }

    private static final Instant PERFORMANCE_START =
            Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant PERFORMANCE_END =
            Instant.parse("2026-12-01T00:00:00Z");

    private Document performanceRow(
            String categoryId,
            long capturedCount,
            String grossVolume,
            long refundedCount,
            String refundVolume,
            String commission) {

        return new Document("_id", categoryId)
                .append("capturedPaymentCount", capturedCount)
                .append("grossVolume",
                        new Decimal128(new BigDecimal(grossVolume)))
                .append("refundedPaymentCount", refundedCount)
                .append("refundVolume",
                        new Decimal128(new BigDecimal(refundVolume)))
                .append("capturedCommission",
                        new Decimal128(new BigDecimal(commission)))
                .append("invalidPaymentCount", 0L);
    }

    private void mockPerformanceResults(List<Document> documents) {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenReturn(new AggregationResults<>(
                        documents, new Document()));
    }

    @Test
    void shouldReturnCategoryFinancialPerformance() {

        mockPerformanceResults(List.of(
                performanceRow(
                        "category-b", 1L, "2000.00",
                        0L, "0.00", "200.00"),
                performanceRow(
                        null, 1L, "500.00",
                        0L, "0.00", "50.00"),
                performanceRow(
                        "category-a", 3L, "10000.00",
                        2L, "3000.00", "1000.00")));

        var result = service.getCategoryFinancialPerformanceSummaries(
                PERFORMANCE_START, PERFORMANCE_END);

        assertEquals(3, result.size());

        var first = result.get(0);

        assertEquals("category-a", first.categoryId());
        assertEquals(3L, first.capturedPaymentCount());
        assertEquals(new BigDecimal("10000.00"), first.grossVolume());
        assertEquals(2L, first.refundedPaymentCount());
        assertEquals(new BigDecimal("3000.00"), first.refundVolume());
        assertEquals(new BigDecimal("7000.00"), first.netVolume());
        assertEquals(new BigDecimal("1000.00"),
                first.capturedCommission());
        assertEquals("LKR", first.currency());

        assertEquals("category-b", result.get(1).categoryId());
        assertNull(result.get(2).categoryId());

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.remove(0));
    }

    @Test
    void shouldReturnEmptyCategoryFinancialPerformance() {

        mockPerformanceResults(List.of());

        assertTrue(service.getCategoryFinancialPerformanceSummaries(
                PERFORMANCE_START, PERFORMANCE_END).isEmpty());
    }

    @Test
    void shouldSupportFullyRefundedCategoryPerformance() {

        mockPerformanceResults(List.of(
                performanceRow(
                        "category-a", 2L, "3000.00",
                        2L, "3000.00", "300.00")));

        var result = service.getCategoryFinancialPerformanceSummaries(
                PERFORMANCE_START, PERFORMANCE_END).get(0);

        assertEquals(new BigDecimal("0.00"), result.netVolume());
        assertEquals(new BigDecimal("300.00"),
                result.capturedCommission());
        assertEquals(2L, result.refundedPaymentCount());
    }

    @Test
    void shouldSupportZeroRefundAndCommissionTotals() {

        Document row = performanceRow(
                "category-a", 1L, "1000.0000",
                0L, "0.00", "0.00");

        row.put("refundVolume", 0);
        row.put("capturedCommission", 0L);

        mockPerformanceResults(List.of(row));

        var result = service.getCategoryFinancialPerformanceSummaries(
                PERFORMANCE_START, PERFORMANCE_END).get(0);

        assertEquals(new BigDecimal("1000.00"), result.grossVolume());
        assertEquals(new BigDecimal("1000.00"), result.netVolume());
        assertEquals(new BigDecimal("0.00"), result.refundVolume());
        assertEquals(new BigDecimal("0.00"),
                result.capturedCommission());
        assertEquals(0L, result.refundedPaymentCount());
    }

    @Test
    void shouldRejectInvalidCategoryPerformanceIntervals() {

        assertThrows(
                NullPointerException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        null, PERFORMANCE_END));

        assertThrows(
                NullPointerException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_START, null));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_START, PERFORMANCE_START));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_END, PERFORMANCE_START));

        verify(mongoTemplate, never()).aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class));
    }

    @Test
    void shouldRejectDuplicateCategoryPerformanceGroups() {

        for (String categoryId : new String[]{"category-a", null}) {

            mockPerformanceResults(List.of(
                    performanceRow(
                            categoryId, 1L, "1000.00",
                            0L, "0.00", "100.00"),
                    performanceRow(
                            categoryId, 1L, "2000.00",
                            0L, "0.00", "200.00")));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryFinancialPerformanceSummaries(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectMalformedCategoryPerformanceIdentifiers() {

        for (Object categoryId : List.of("", "   ", 123)) {

            Document row = performanceRow(
                    "category-a", 1L, "1000.00",
                    0L, "0.00", "100.00");

            row.put("_id", categoryId);

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryFinancialPerformanceSummaries(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectInvalidCategoryPerformanceCounts() {

        for (Document row : List.of(
                performanceRow(
                        "category-a", 0L, "1000.00",
                        0L, "0.00", "100.00"),
                performanceRow(
                        "category-a", 1L, "1000.00",
                        -1L, "0.00", "100.00"),
                performanceRow(
                        "category-a", 1L, "1000.00",
                        2L, "100.00", "100.00"))) {

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryFinancialPerformanceSummaries(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectInconsistentCategoryPerformanceTotals() {

        for (Document row : List.of(
                performanceRow(
                        "category-a", 1L, "1000.00",
                        1L, "1001.00", "100.00"),
                performanceRow(
                        "category-a", 1L, "1000.00",
                        0L, "0.00", "1001.00"),
                performanceRow(
                        "category-a", 1L, "1000.00",
                        0L, "100.00", "100.00"),
                performanceRow(
                        "category-a", 1L, "1000.00",
                        1L, "0.00", "100.00"))) {

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryFinancialPerformanceSummaries(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectInvalidCategoryPerformanceMoney() {

        for (String field : List.of(
                "grossVolume", "refundVolume", "capturedCommission")) {

            for (Object invalidValue : List.of(
                    "100.00",
                    new Decimal128(new BigDecimal("-1.00")),
                    new Decimal128(new BigDecimal("1.001")))) {

                Document row = performanceRow(
                        "category-a", 1L, "1000.00",
                        1L, "100.00", "100.00");

                row.put(field, invalidValue);

                mockPerformanceResults(List.of(row));

                assertThrows(
                        IllegalStateException.class,
                        () -> service.getCategoryFinancialPerformanceSummaries(
                                PERFORMANCE_START, PERFORMANCE_END));
            }
        }
    }

    @Test
    void shouldRejectMissingCategoryPerformanceAggregationValues() {

        for (String field : List.of(
                "capturedPaymentCount",
                "refundedPaymentCount",
                "grossVolume",
                "refundVolume",
                "capturedCommission")) {

            Document row = performanceRow(
                    "category-a", 1L, "1000.00",
                    0L, "0.00", "100.00");

            row.remove(field);

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCategoryFinancialPerformanceSummaries(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldUseDatabaseAggregationForCategoryPerformance() {

        mockPerformanceResults(List.of());

        service.getCategoryFinancialPerformanceSummaries(
                PERFORMANCE_START, PERFORMANCE_END);

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$gte", PERFORMANCE_START)
                        .append("$lt", PERFORMANCE_END),
                match.get("paidAt"));

        assertEquals(
                new Document("$in", List.of(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertEquals("$categoryId", group.get("_id"));

        assertEquals(
                new Document("$sum", 1),
                group.get("capturedPaymentCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("grossVolume"));

        assertEquals(
                new Document("$sum", "$refundedAmount"),
                group.get("refundVolume"));

        assertEquals(
                new Document("$sum", "$commissionAmount"),
                group.get("capturedCommission"));

        Document refundedCount = group.get(
                "refundedPaymentCount", Document.class);

        assertNotNull(refundedCount);
        assertTrue(refundedCount.containsKey("$sum"));

        Document conditional = refundedCount.get(
                "$sum", Document.class);

        assertTrue(conditional.containsKey("$cond"));
    }

    @Test
    void shouldRejectCategoryPerformanceWithInvalidPaymentRecords() {

        Document row = performanceRow(
                "category-a", 2L, "2000.00",
                0L, "0.00", "100.00");

        row.put("invalidPaymentCount", 1L);

        mockPerformanceResults(List.of(row));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_START, PERFORMANCE_END));
    }

    @Test
    void shouldRejectMissingCategoryPerformanceIntegrityCount() {

        Document row = performanceRow(
                "category-a", 1L, "1000.00",
                0L, "0.00", "100.00");

        row.remove("invalidPaymentCount");

        mockPerformanceResults(List.of(row));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_START, PERFORMANCE_END));
    }

    @Test
    void shouldPropagateCategoryPerformanceDatabaseFailure() {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class)))
                .thenThrow(new DataAccessResourceFailureException(
                        "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.getCategoryFinancialPerformanceSummaries(
                        PERFORMANCE_START, PERFORMANCE_END));
    }

    private Document capturedSummaryRow(
            long count,
            String gross,
            String refund,
            String commission) {

        return new Document("_id", null)
                .append("capturedPaymentCount", count)
                .append("grossVolume",
                        new Decimal128(new BigDecimal(gross)))
                .append("refundVolume",
                        new Decimal128(new BigDecimal(refund)))
                .append("capturedCommission",
                        new Decimal128(new BigDecimal(commission)))
                .append("invalidPaymentCount", 0L);
    }

    @Test
    void shouldReturnCapturedFinancialSummary() {

        mockPerformanceResults(List.of(
                capturedSummaryRow(
                        3L, "10000.75", "2500.25", "1000.08")));

        var result = service.getCapturedFinancialSummary(
                PERFORMANCE_START, PERFORMANCE_END);

        assertEquals(3L, result.capturedPaymentCount());
        assertEquals(new BigDecimal("10000.75"), result.grossVolume());
        assertEquals(new BigDecimal("2500.25"), result.refundVolume());
        assertEquals(new BigDecimal("7500.50"), result.netVolume());
        assertEquals(new BigDecimal("1000.08"),
                result.capturedCommission());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldReturnEmptyCapturedFinancialSummary() {

        mockPerformanceResults(List.of());

        var result = service.getCapturedFinancialSummary(
                PERFORMANCE_START, PERFORMANCE_END);

        assertEquals(0L, result.capturedPaymentCount());
        assertEquals(new BigDecimal("0.00"), result.grossVolume());
        assertEquals(new BigDecimal("0.00"), result.refundVolume());
        assertEquals(new BigDecimal("0.00"), result.netVolume());
        assertEquals(new BigDecimal("0.00"),
                result.capturedCommission());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldPreserveCapturedCommissionAfterFullRefund() {

        mockPerformanceResults(List.of(
                capturedSummaryRow(
                        1L, "1000.00", "1000.00", "100.00")));

        var result = service.getCapturedFinancialSummary(
                PERFORMANCE_START, PERFORMANCE_END);

        assertEquals(new BigDecimal("0.00"), result.netVolume());
        assertEquals(new BigDecimal("100.00"),
                result.capturedCommission());
    }

    @Test
    void shouldNormalizeCapturedFinancialSummaryMoney() {

        Document row = capturedSummaryRow(
                1L, "1000.0000", "0.00", "0.00");

        row.put("refundVolume", 0);
        row.put("capturedCommission", 0L);

        mockPerformanceResults(List.of(row));

        var result = service.getCapturedFinancialSummary(
                PERFORMANCE_START, PERFORMANCE_END);

        assertEquals(new BigDecimal("1000.00"), result.grossVolume());
        assertEquals(new BigDecimal("1000.00"), result.netVolume());
        assertEquals(new BigDecimal("0.00"), result.refundVolume());
        assertEquals(new BigDecimal("0.00"),
                result.capturedCommission());
    }

    @Test
    void shouldRejectInvalidCapturedFinancialSummaryIntervals() {

        assertThrows(
                NullPointerException.class,
                () -> service.getCapturedFinancialSummary(
                        null, PERFORMANCE_END));

        assertThrows(
                NullPointerException.class,
                () -> service.getCapturedFinancialSummary(
                        PERFORMANCE_START, null));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCapturedFinancialSummary(
                        PERFORMANCE_START, PERFORMANCE_START));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getCapturedFinancialSummary(
                        PERFORMANCE_END, PERFORMANCE_START));

        verify(mongoTemplate, never()).aggregate(
                any(Aggregation.class),
                eq(Payment.class),
                eq(Document.class));
    }

    @Test
    void shouldRejectMultipleCapturedFinancialSummaryGroups() {

        mockPerformanceResults(List.of(
                capturedSummaryRow(
                        1L, "1000.00", "0.00", "100.00"),
                capturedSummaryRow(
                        1L, "2000.00", "0.00", "200.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getCapturedFinancialSummary(
                        PERFORMANCE_START, PERFORMANCE_END));
    }

    @Test
    void shouldRejectInvalidCapturedFinancialSummaryCounts() {

        for (Object count : List.of(0L, -1L, "1")) {

            Document row = capturedSummaryRow(
                    1L, "1000.00", "0.00", "100.00");

            row.put("capturedPaymentCount", count);

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCapturedFinancialSummary(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectCapturedFinancialSummaryIntegrityFailures() {

        for (Object count : List.of(1L, -1L, "0")) {

            Document row = capturedSummaryRow(
                    1L, "1000.00", "0.00", "100.00");

            row.put("invalidPaymentCount", count);

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCapturedFinancialSummary(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectMissingCapturedFinancialSummaryFields() {

        for (String field : List.of(
                "capturedPaymentCount",
                "grossVolume",
                "refundVolume",
                "capturedCommission",
                "invalidPaymentCount")) {

            Document row = capturedSummaryRow(
                    1L, "1000.00", "0.00", "100.00");

            row.remove(field);

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCapturedFinancialSummary(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldRejectInvalidCapturedFinancialSummaryMoney() {

        for (String field : List.of(
                "grossVolume", "refundVolume", "capturedCommission")) {

            for (Object value : List.of(
                    "100.00",
                    new Decimal128(new BigDecimal("-1.00")),
                    new Decimal128(new BigDecimal("1.001")))) {

                Document row = capturedSummaryRow(
                        1L, "1000.00", "100.00", "100.00");

                row.put(field, value);

                mockPerformanceResults(List.of(row));

                assertThrows(
                        IllegalStateException.class,
                        () -> service.getCapturedFinancialSummary(
                                PERFORMANCE_START, PERFORMANCE_END));
            }
        }
    }

    @Test
    void shouldRejectInconsistentCapturedFinancialSummaryTotals() {

        for (Document row : List.of(
                capturedSummaryRow(
                        1L, "1000.00", "1001.00", "100.00"),
                capturedSummaryRow(
                        1L, "1000.00", "0.00", "1001.00"),
                capturedSummaryRow(
                        1L, "0.00", "0.00", "0.00"))) {

            mockPerformanceResults(List.of(row));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getCapturedFinancialSummary(
                            PERFORMANCE_START, PERFORMANCE_END));
        }
    }

    @Test
    void shouldAggregateCapturedFinancialSummaryInDatabase() {

        mockPerformanceResults(List.of());

        service.getCapturedFinancialSummary(
                PERFORMANCE_START, PERFORMANCE_END);

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(Payment.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$gte", PERFORMANCE_START)
                        .append("$lt", PERFORMANCE_END),
                match.get("paidAt"));

        assertEquals(
                new Document("$in", List.of(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertNull(group.get("_id"));

        assertEquals(
                new Document("$sum", 1),
                group.get("capturedPaymentCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("grossVolume"));

        assertEquals(
                new Document("$sum", "$refundedAmount"),
                group.get("refundVolume"));

        assertEquals(
                new Document("$sum", "$commissionAmount"),
                group.get("capturedCommission"));

        assertNotNull(group.get("invalidPaymentCount"));
    }


    private void mockPendingRefundAggregationResults(
            List<Document> documents) {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(RefundOperation.class),
                eq(Document.class)))
                .thenReturn(new org.springframework.data.mongodb.core
                        .aggregation.AggregationResults<>(
                                documents, new Document()));
    }

    @Test
    void shouldReturnPendingRefundSummary() {

        mockPendingRefundAggregationResults(List.of(
                new Document("refundCount", 4)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("12500.75")))));

        var result = service.getPendingRefundSummary();

        assertEquals(4L, result.count());
        assertEquals(new BigDecimal("12500.75"), result.amount());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldReturnEmptyPendingRefundSummary() {

        mockPendingRefundAggregationResults(List.of());

        var result = service.getPendingRefundSummary();

        assertEquals(0L, result.count());
        assertEquals(new BigDecimal("0.00"), result.amount());
        assertEquals("LKR", result.currency());
    }

    @Test
    void shouldSupportLongPendingRefundCount() {

        mockPendingRefundAggregationResults(List.of(
                new Document("refundCount", 3000000000L)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("3000000000.00")))));

        var result = service.getPendingRefundSummary();

        assertEquals(3000000000L, result.count());
    }

    @Test
    void shouldRejectInvalidPendingRefundSummaryCountType() {

        mockPendingRefundAggregationResults(List.of(
                new Document("refundCount", "4")
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("1000.00")))));

        assertThrows(
                IllegalStateException.class,
                () -> service.getPendingRefundSummary());
    }

    @Test
    void shouldRejectNonPositivePendingRefundSummaryCount() {

        for (long count : List.of(0L, -1L)) {

            mockPendingRefundAggregationResults(List.of(
                    new Document("refundCount", count)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal("1000.00")))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getPendingRefundSummary());
        }
    }

    @Test
    void shouldRejectInvalidPendingRefundAmountType() {

        mockPendingRefundAggregationResults(List.of(
                new Document("refundCount", 4)
                        .append("totalAmount", "1000.00")));

        assertThrows(
                IllegalStateException.class,
                () -> service.getPendingRefundSummary());
    }

    @Test
    void shouldRejectInvalidPendingRefundAmounts() {

        for (String amount : List.of(
                "0.00", "-100.00", "100.123")) {

            mockPendingRefundAggregationResults(List.of(
                    new Document("refundCount", 1)
                            .append("totalAmount",
                                    new Decimal128(
                                            new BigDecimal(amount)))));

            assertThrows(
                    IllegalStateException.class,
                    () -> service.getPendingRefundSummary());
        }
    }

    @Test
    void shouldNormalizePendingRefundSummaryAmount() {

        mockPendingRefundAggregationResults(List.of(
                new Document("refundCount", 1)
                        .append("totalAmount",
                                new Decimal128(
                                        new BigDecimal("1000.0000")))));

        var result = service.getPendingRefundSummary();

        assertEquals(new BigDecimal("1000.00"), result.amount());
    }

    @Test
    void shouldAggregateOnlyUnresolvedLkrRefundOperations() {

        mockPendingRefundAggregationResults(List.of());

        service.getPendingRefundSummary();

        ArgumentCaptor<Aggregation> captor =
                ArgumentCaptor.forClass(Aggregation.class);

        verify(mongoTemplate).aggregate(
                captor.capture(),
                eq(RefundOperation.class),
                eq(Document.class));

        var pipeline = captor.getValue()
                .toPipeline(Aggregation.DEFAULT_CONTEXT);

        assertEquals(2, pipeline.size());

        Document match = pipeline.get(0)
                .get("$match", Document.class);

        assertEquals("LKR", match.get("currency"));

        assertEquals(
                new Document("$in", List.of(
                        RefundStatus.PENDING,
                        RefundStatus.PROCESSING,
                        RefundStatus.REQUIRES_RECONCILIATION)),
                match.get("status"));

        Document group = pipeline.get(1)
                .get("$group", Document.class);

        assertEquals(
                new Document("$sum", 1),
                group.get("refundCount"));

        assertEquals(
                new Document("$sum", "$amount"),
                group.get("totalAmount"));
    }

    @Test
    void shouldPropagatePendingRefundSummaryDatabaseFailure() {

        when(mongoTemplate.aggregate(
                any(Aggregation.class),
                eq(RefundOperation.class),
                eq(Document.class)))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.getPendingRefundSummary());
    }
}