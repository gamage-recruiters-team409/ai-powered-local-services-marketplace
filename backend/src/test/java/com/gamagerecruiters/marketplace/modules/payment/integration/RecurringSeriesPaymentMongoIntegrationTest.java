package com.gamagerecruiters.marketplace.modules.payment.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import org.bson.Document;
import org.bson.types.Decimal128;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPORTING_TESTS",
        matches = "true")
class RecurringSeriesPaymentMongoIntegrationTest {

    private static final String DATABASE_PREFIX =
            "wp07_recurring_mapping_";

    private static final String COLLECTION =
            "recurring_series_payments";

    private static final Instant ACCEPTED =
            Instant.parse("2026-12-01T08:00:00Z");

    private static final Instant DUE =
            ACCEPTED.plusSeconds(86400);

    private static final Instant CREATED =
            ACCEPTED.plusSeconds(3600);

    private MongoClient client;
    private MongoTemplate mongoTemplate;
    private String databaseName;

    @BeforeEach
    void setUp() {
        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://localhost:27017/"
                        + "?serverSelectionTimeoutMS=5000");

        mongoTemplate = new MongoTemplate(client, databaseName);
    }

    @AfterEach
    void cleanUp() {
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
    void persistsAndRestoresImmutableSeriesPayment() {
        var original = payment();

        mongoTemplate.insert(original);

        var restored = mongoTemplate.findById(
                original.id(), RecurringSeriesPayment.class);

        assertNotNull(restored);
        assertEquals(original, restored);

        assertEquals(new BigDecimal("15000.00"),
                restored.totalAmount());

        assertEquals(new BigDecimal("1500.00"),
                restored.plan().totalCommissionAmount());

        assertEquals(new BigDecimal("13500.00"),
                restored.plan().totalProviderAmount());

        assertThrows(UnsupportedOperationException.class,
                () -> restored.plan().allocations().clear());
    }

    @Test
    void storesNestedFinancialValuesAsDecimal128() {
        var payment = payment();

        mongoTemplate.insert(payment);

        Document stored = rawPayment(payment.id());

        Document plan = stored.get("plan", Document.class);

        assertNotNull(plan);

        List<Document> allocations =
                plan.getList("allocations", Document.class);

        assertEquals(3, allocations.size());

        for (Document allocation : allocations) {

            Decimal128 amount = assertInstanceOf(
                    Decimal128.class, allocation.get("amount"));

            Decimal128 commissionRate = assertInstanceOf(
                    Decimal128.class, allocation.get("commissionRate"));

            Decimal128 commissionAmount = assertInstanceOf(
                    Decimal128.class, allocation.get("commissionAmount"));

            assertEquals(new BigDecimal("5000.00"),
                    amount.bigDecimalValue());

            assertEquals(new BigDecimal("0.10"),
                    commissionRate.bigDecimalValue());

            assertEquals(new BigDecimal("500.00"),
                    commissionAmount.bigDecimalValue());
        }
    }

    @Test
    void preventsDuplicateInitialSeriesIdentity() {
        var original = payment();

        mongoTemplate.insert(original);

        var duplicate = RecurringSeriesPayment.initiate(
                original.plan(), CREATED.plusSeconds(1));

        assertThrows(DuplicateKeyException.class,
                () -> mongoTemplate.insert(duplicate));

        assertEquals(1L,
                mongoTemplate.getCollection(COLLECTION)
                        .countDocuments());

        assertEquals(original,
                mongoTemplate.findById(
                        original.id(), RecurringSeriesPayment.class));
    }

    @Test
    void preservesHistoricalCategoryAndLegacyNullCategory() {
        var payment = payment();

        mongoTemplate.insert(payment);

        var restored = mongoTemplate.findById(
                payment.id(), RecurringSeriesPayment.class);

        assertNotNull(restored);

        assertEquals("category-1",
                restored.plan().allocations().get(0).categoryId());

        assertNull(
                restored.plan().allocations().get(1).categoryId());
    }

    @Test
    void restoresActiveCheckoutReservationMetadata() {
        var initial = payment();

        var reserved = new RecurringSeriesPayment(
                initial.id(),
                initial.plan(),
                RecurringSeriesPayment.Status.INITIATED,
                null,
                null,
                "reservation-1",
                CREATED,
                true,
                CREATED,
                CREATED.plusSeconds(1),
                null);

        mongoTemplate.insert(reserved);

        assertEquals(reserved,
                mongoTemplate.findById(
                        reserved.id(), RecurringSeriesPayment.class));
    }

    @Test
    void restoresCapturedGatewayMetadata() {
        var initial = payment();

        Instant capturedAt = CREATED.plusSeconds(60);

        var captured = new RecurringSeriesPayment(
                initial.id(),
                initial.plan(),
                RecurringSeriesPayment.Status.CAPTURED,
                "cs_test_series",
                "pi_test_series",
                null,
                null,
                null,
                CREATED,
                capturedAt,
                capturedAt);

        mongoTemplate.insert(captured);

        assertEquals(captured,
                mongoTemplate.findById(
                        captured.id(), RecurringSeriesPayment.class));
    }

    @Test
    void keepsSeriesAggregateOutsideVisitPaymentCollection() {
        mongoTemplate.insert(payment());

        assertEquals(1L,
                mongoTemplate.getCollection(COLLECTION)
                        .countDocuments());

        assertEquals(0L,
                mongoTemplate.getCollection("payments")
                        .countDocuments());
    }

    private Document rawPayment(String id) {
        Document stored = mongoTemplate.getCollection(COLLECTION)
                .find(new Document("_id", id))
                .first();

        assertNotNull(stored);

        return stored;
    }

    private RecurringSeriesPayment payment() {
        var plan = new RecurringPaymentPlan(
                "series-1",
                "customer-1",
                "LKR",
                DUE,
                List.of(
                        allocation("booking-1", "category-1"),
                        allocation("booking-2", null),
                        allocation("booking-3", "category-1")));

        return RecurringSeriesPayment.initiate(plan, CREATED);
    }

    private RecurringPaymentAllocation allocation(
            String bookingId, String categoryId) {

        return new RecurringPaymentAllocation(
                bookingId,
                "customer-1",
                "provider-1",
                categoryId,
                new BigDecimal("5000.00"),
                "LKR",
                new BigDecimal("0.10"),
                new BigDecimal("500.00"),
                ACCEPTED.minusSeconds(3600),
                ACCEPTED,
                DUE);
    }
}
