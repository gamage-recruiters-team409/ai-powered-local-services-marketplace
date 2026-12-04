package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;

import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.initializer.RecurringSeriesPaymentIndexInitializer;
import com.gamagerecruiters.marketplace.modules.payment.service.RecurringSeriesCheckoutReservationService;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPLICA_TESTS",
        matches = "true")
class RecurringSeriesCheckoutMongoIntegrationTest {

    private static final String PREFIX =
            "wp07_series_checkout_";

    private static final String COLLECTION =
            "recurring_series_payments";

    private MongoClient client;
    private MongoTemplate mongoTemplate;
    private String databaseName;

    private RecurringSeriesCheckoutReservationService service;
    private RecurringSeriesPaymentIndexInitializer initializer;

    private String paymentId;

    @BeforeEach
    void setUp() {

        databaseName = PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://127.0.0.1:27018/"
                + "?replicaSet=wp07test"
                + "&directConnection=true"
                + "&serverSelectionTimeoutMS=5000");

        mongoTemplate = new MongoTemplate(client, databaseName);

        initializer =
                new RecurringSeriesPaymentIndexInitializer(mongoTemplate);

        initializer.initializeIndexes();

        service =
                new RecurringSeriesCheckoutReservationService(mongoTemplate);

        paymentId = insertSeries("series-1", false).id();
    }

    @AfterEach
    void cleanUp() {

        if (client != null) {
            try {
                if (databaseName != null
                        && databaseName.startsWith(PREFIX)) {

                    client.getDatabase(databaseName).drop();
                }
            } finally {
                client.close();
            }
        }
    }

    @Test
    void reservesOnlyOnce() {

        String token = service.tryReserve(paymentId);

        assertNotNull(token);
        assertNull(service.tryReserve(paymentId));

        RecurringSeriesPayment stored = service.findById(paymentId);

        assertEquals(token, stored.checkoutReservationToken());
        assertNotNull(stored.checkoutReservedAt());
        assertEquals(Boolean.FALSE, stored.checkoutSubmissionStarted());
    }

    @Test
    void rejectsReservationAfterDeadline() {

        String expiredId = insertSeries("expired-series", true).id();

        assertNull(service.tryReserve(expiredId));

        assertNull(service.findById(expiredId)
                .checkoutReservationToken());
    }

    @Test
    void rejectsWrongReservationOwner() {

        String token = service.tryReserve(paymentId);
        String wrongToken = UUID.randomUUID().toString();

        assertFalse(service.markSubmissionStarted(
                paymentId, wrongToken));

        assertFalse(service.releaseUnsubmittedReservation(
                paymentId, wrongToken));

        assertFalse(service.attachSession(
                paymentId, wrongToken, "cs_test_wrong"));

        assertEquals(token, service.findById(paymentId)
                .checkoutReservationToken());
    }

    @Test
    void releasesOnlyUnsubmittedReservation() {

        String token = service.tryReserve(paymentId);

        assertTrue(service.releaseUnsubmittedReservation(
                paymentId, token));

        RecurringSeriesPayment stored = service.findById(paymentId);

        assertNull(stored.checkoutReservationToken());
        assertNull(stored.checkoutReservedAt());
        assertNull(stored.checkoutSubmissionStarted());

        String nextToken = service.tryReserve(paymentId);

        assertNotNull(nextToken);
        assertNotEquals(token, nextToken);
    }

    @Test
    void preventsReleaseAfterSubmissionStarted() {

        String token = service.tryReserve(paymentId);

        assertTrue(service.markSubmissionStarted(paymentId, token));

        assertFalse(service.markSubmissionStarted(paymentId, token));

        assertFalse(service.releaseUnsubmittedReservation(
                paymentId, token));

        assertEquals(Boolean.TRUE, service.findById(paymentId)
                .checkoutSubmissionStarted());

        assertNull(service.tryReserve(paymentId));
    }

    @Test
    void preventsAttachmentBeforeSubmission() {

        String token = service.tryReserve(paymentId);

        assertFalse(service.attachSession(
                paymentId, token, "cs_test_early"));

        assertNull(service.findById(paymentId).gatewayRef());
    }

    @Test
    void attachesSessionAndClearsReservationAtomically() {

        String token = service.tryReserve(paymentId);

        assertTrue(service.markSubmissionStarted(paymentId, token));

        assertTrue(service.attachSession(
                paymentId, token, "cs_test_series"));

        RecurringSeriesPayment stored = service.findById(paymentId);

        assertEquals("cs_test_series", stored.gatewayRef());
        assertNull(stored.checkoutReservationToken());
        assertNull(stored.checkoutReservedAt());
        assertNull(stored.checkoutSubmissionStarted());

        assertEquals(
                RecurringSeriesPayment.Status.INITIATED,
                stored.status());

        assertNull(stored.gatewayPaymentIntentId());
        assertNull(stored.paidAt());
        assertNull(service.tryReserve(paymentId));

        assertFalse(service.attachSession(
                paymentId, token, "cs_test_replacement"));
    }

    @Test
    void rejectsMalformedSessionReference() {

        String token = service.tryReserve(paymentId);

        assertTrue(service.markSubmissionStarted(paymentId, token));

        assertThrows(IllegalArgumentException.class,
                () -> service.attachSession(
                        paymentId, token, "invalid-session"));

        assertEquals(token, service.findById(paymentId)
                .checkoutReservationToken());
    }

    @Test
    void permitsOnlyOneConcurrentReservation() throws Exception {

        var executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        java.util.concurrent.Callable<String> task = () -> {

            ready.countDown();

            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start timeout");
            }

            return service.tryReserve(paymentId);
        };

        try {
            var first = executor.submit(task);
            var second = executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            String firstToken = first.get(20, TimeUnit.SECONDS);
            String secondToken = second.get(20, TimeUnit.SECONDS);

            assertTrue((firstToken == null) != (secondToken == null));

            assertEquals(
                    firstToken != null ? firstToken : secondToken,
                    service.findById(paymentId)
                            .checkoutReservationToken());

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(executor.awaitTermination(
                    10, TimeUnit.SECONDS));
        }
    }

    @Test
    void rejectsDuplicateGatewaySessionAndPreservesReservation() {

        String secondId = insertSeries("series-2", false).id();

        String firstToken = service.tryReserve(paymentId);
        String secondToken = service.tryReserve(secondId);

        assertTrue(service.markSubmissionStarted(
                paymentId, firstToken));

        assertTrue(service.markSubmissionStarted(
                secondId, secondToken));

        assertTrue(service.attachSession(
                paymentId, firstToken, "cs_test_duplicate"));

        assertThrows(DuplicateKeyException.class,
                () -> service.attachSession(
                        secondId, secondToken, "cs_test_duplicate"));

        RecurringSeriesPayment stored = service.findById(secondId);

        assertNull(stored.gatewayRef());
        assertEquals(secondToken, stored.checkoutReservationToken());
        assertEquals(Boolean.TRUE, stored.checkoutSubmissionStarted());
    }

    @Test
    void rejectsDuplicatePaymentIntentReferences() {

        // Raw BSON fixtures verify the database constraint only.
        var collection = mongoTemplate.getCollection(COLLECTION);

        collection.insertOne(
                new Document("_id", "intent-fixture-1")
                        .append("gatewayPaymentIntentId", "pi_test_same"));

        assertThrows(com.mongodb.MongoWriteException.class,
                () -> collection.insertOne(
                        new Document("_id", "intent-fixture-2")
                                .append("gatewayPaymentIntentId",
                                        "pi_test_same")));
    }

    @Test
    void indexInitializationIsIdempotent() {

        initializer.initializeIndexes();
        initializer.initializeIndexes();

        var indexes = mongoTemplate.getCollection(COLLECTION)
                .listIndexes()
                .into(new java.util.ArrayList<Document>());

        assertEquals(4, indexes.size());

        assertTrue(indexes.stream().anyMatch(index ->
                "gatewayRef_1".equals(index.getString("name"))
                        && Boolean.TRUE.equals(index.get("unique"))));

        assertTrue(indexes.stream().anyMatch(index ->
                "gatewayPaymentIntentId_1".equals(index.getString("name"))
                        && Boolean.TRUE.equals(index.get("unique"))));
    }

    @Test
    void rejectsIncompatibleIndexWithoutDeletingIt() {

        // Isolated test database only.
        var collection = mongoTemplate.getCollection(COLLECTION);

        collection.dropIndex("gatewayRef_1");

        collection.createIndex(
                new Document("gatewayRef", 1),
                new IndexOptions().name("gatewayRef_1"));

        assertThrows(IllegalStateException.class,
                initializer::initializeIndexes);

        var indexes = collection.listIndexes()
                .into(new java.util.ArrayList<Document>());

        assertTrue(indexes.stream().anyMatch(index ->
                "gatewayRef_1".equals(index.getString("name"))
                        && !Boolean.TRUE.equals(index.get("unique"))));
    }

    @Test
    void preservesFinancialPlanAcrossMongoRoundTrip() {

        RecurringSeriesPayment original =
                insertSeries("round-trip-series", false);

        RecurringSeriesPayment restored =
                service.findById(original.id());

        assertNotNull(restored);

        assertEquals(original.plan(), restored.plan());

        assertEquals(
                original.totalAmount(),
                restored.totalAmount());

        assertEquals(
                original.plan().allocations(),
                restored.plan().allocations());

        assertEquals(
                original.plan().paymentDueAt(),
                restored.plan().paymentDueAt());
    }

    private RecurringSeriesPayment insertSeries(
            String seriesId,
            boolean expired) {

        Instant now = Instant.now();

        Instant acceptedAt = expired
                ? now.minusSeconds(90000)
                : now.minusSeconds(60);

        Instant dueAt = acceptedAt.plusSeconds(86400);

        RecurringPaymentAllocation allocation =
                new RecurringPaymentAllocation(
                        seriesId + "-booking",
                        "customer-1",
                        "provider-1",
                        "category-1",
                        new BigDecimal("5000.00"),
                        "LKR",
                        new BigDecimal("0.10"),
                        new BigDecimal("500.00"),
                        acceptedAt.minusSeconds(60),
                        acceptedAt,
                        dueAt);

        RecurringPaymentPlan plan =
                new RecurringPaymentPlan(
                        seriesId,
                        "customer-1",
                        "LKR",
                        dueAt,
                        List.of(allocation));

        RecurringSeriesPayment payment =
                RecurringSeriesPayment.initiate(
                        plan,
                        acceptedAt.plusSeconds(10));

        return mongoTemplate.insert(payment);
    }
}
