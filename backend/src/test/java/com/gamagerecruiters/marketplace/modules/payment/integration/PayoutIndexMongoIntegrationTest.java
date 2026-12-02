
package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.testcontainers.containers.MongoDBContainer;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import com.gamagerecruiters.marketplace.modules.payment.initializer.PayoutIndexInitializer;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;

/**
 * Verifies WP07 payout uniqueness constraints against isolated Testcontainers MongoDB.
 *
 * <p>
 * Every test uses an isolated temporary database in the test container.
 * Only that temporary database is dropped during cleanup.
 * </p>
 */
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class PayoutIndexMongoIntegrationTest {

    private static final MongoDBContainer MONGO =
            new MongoDBContainer("mongo:7.0");

    @BeforeAll
    static void startContainer() {
        if (!MONGO.isRunning()) {
            MONGO.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (MONGO.isRunning()) {
            MONGO.stop();
        }
    }

    /**
     * Verifies index creation, idempotent initialization, and real
     * MongoDB duplicate-key rejection for all three financial collections.
     */
    @Test
    void createsAndEnforcesPayoutUniqueIndexes() {
        String databaseName = temporaryDatabaseName("wp07_payout_indexes_");

        try (MongoClient client = MongoClients.create(MONGO.getReplicaSetUrl())) {
            MongoTemplate template = template(client, databaseName);

            MongoCollection<Document> payouts = collection(
                    client, databaseName, "provider_payouts");
            MongoCollection<Document> holds = collection(
                    client, databaseName, "dispute_payout_holds");
            MongoCollection<Document> allocations = collection(
                    client, databaseName, "payout_allocations");

            try {
                PayoutIndexInitializer initializer = new PayoutIndexInitializer(template);

                // Running initialization twice must be safe.
                initializer.initializeIndexes();
                initializer.initializeIndexes();

                assertUniqueIndex(
                        payouts,
                        "requestKey_1",
                        new Document("requestKey", 1));

                assertUniqueIndex(
                        holds,
                        "disputeId_1",
                        new Document("disputeId", 1));

                assertUniqueIndex(
                        allocations,
                        "uq_payout_payment_booking",
                        new Document("payoutId", 1)
                                .append("paymentId", 1)
                                .append("bookingId", 1));

                // Request-key uniqueness protects payout idempotency.
                payouts.insertOne(new Document("_id", "payout-1")
                        .append("requestKey", "request-1"));

                MongoWriteException duplicateRequest = assertThrows(
                        MongoWriteException.class,
                        () -> payouts.insertOne(
                                new Document("_id", "payout-2")
                                        .append("requestKey", "request-1")));

                assertEquals(11000, duplicateRequest.getCode());

                // A different request key must remain valid.
                payouts.insertOne(new Document("_id", "payout-3")
                        .append("requestKey", "request-2"));

                // A dispute must not create duplicate financial holds.
                holds.insertOne(new Document("_id", "hold-1")
                        .append("disputeId", "dispute-1"));

                MongoWriteException duplicateDispute = assertThrows(
                        MongoWriteException.class,
                        () -> holds.insertOne(
                                new Document("_id", "hold-2")
                                        .append("disputeId", "dispute-1")));

                assertEquals(11000, duplicateDispute.getCode());

                // The complete allocation tuple must be unique.
                allocations.insertOne(allocation(
                        "allocation-1", "payout-1", "payment-1", "booking-1"));

                MongoWriteException duplicateAllocation = assertThrows(
                        MongoWriteException.class,
                        () -> allocations.insertOne(allocation(
                                "allocation-2",
                                "payout-1",
                                "payment-1",
                                "booking-1")));

                assertEquals(11000, duplicateAllocation.getCode());

                // Different payment or booking combinations remain valid.
                allocations.insertOne(allocation(
                        "allocation-3", "payout-1", "payment-2", "booking-1"));

                allocations.insertOne(allocation(
                        "allocation-4", "payout-1", "payment-1", "booking-2"));

                assertEquals(2, payouts.countDocuments());
                assertEquals(1, holds.countDocuments());
                assertEquals(3, allocations.countDocuments());

                Document reportingIndex = findIndex(
                        payouts, "currency_1_createdAt_-1__id_-1");

                assertNotNull(reportingIndex);

                Document expectedReportingKey =
                        new Document("currency", 1)
                                .append("createdAt", -1)
                                .append("_id", -1);

                Document actualReportingKey =
                        reportingIndex.get("key", Document.class);

                assertEquals(
                        new ArrayList<>(expectedReportingKey.entrySet()),
                        new ArrayList<>(actualReportingKey.entrySet()));

                assertNotEquals(Boolean.TRUE, reportingIndex.get("unique"));
                assertFalse(reportingIndex.containsKey("partialFilterExpression"));
                assertFalse(reportingIndex.containsKey("sparse"));
                assertFalse(reportingIndex.containsKey("expireAfterSeconds"));
                assertNotEquals(Boolean.TRUE, reportingIndex.get("hidden"));

                // Payouts also have the non-unique reporting index.
                assertEquals(3, indexCount(payouts));
                assertEquals(2, indexCount(holds));
                assertEquals(2, indexCount(allocations));

            } finally {
                client.getDatabase(databaseName).drop();
            }
        }
    }

    /**
     * An incompatible non-unique request-key index must not be replaced.
     */
    @Test
    void rejectsIncompatiblePayoutIndexWithoutDeletingIt() {
        String databaseName = temporaryDatabaseName("wp07_payout_conflict_");

        try (MongoClient client = MongoClients.create(MONGO.getReplicaSetUrl())) {
            MongoTemplate template = template(client, databaseName);
            MongoCollection<Document> payouts = collection(
                    client, databaseName, "provider_payouts");

            try {
                payouts.createIndex(
                        Indexes.ascending("requestKey"),
                        new IndexOptions()
                                .name("requestKey_1")
                                .unique(false));

                PayoutIndexInitializer initializer = new PayoutIndexInitializer(template);

                IllegalStateException error = assertThrows(
                        IllegalStateException.class,
                        initializer::initializeIndexes);

                assertTrue(error.getMessage().contains(
                        "Incompatible WP07 financial index"));

                Document existing = findIndex(payouts, "requestKey_1");

                assertNotNull(existing);
                assertNotEquals(Boolean.TRUE, existing.get("unique"));
                assertEquals(2, indexCount(payouts));

            } finally {
                client.getDatabase(databaseName).drop();
            }
        }
    }

    /**
     * A conflicting allocation index must not be silently replaced.
     */
    @Test
    void rejectsIncompatibleAllocationIndexWithoutDeletingIt() {
        String databaseName = temporaryDatabaseName("wp07_allocation_conflict_");

        try (MongoClient client = MongoClients.create(MONGO.getReplicaSetUrl())) {
            MongoTemplate template = template(client, databaseName);
            MongoCollection<Document> allocations = collection(
                    client, databaseName, "payout_allocations");

            try {
                allocations.createIndex(
                        Indexes.ascending(
                                "payoutId", "paymentId", "bookingId"),
                        new IndexOptions()
                                .name("uq_payout_payment_booking")
                                .unique(false));

                PayoutIndexInitializer initializer = new PayoutIndexInitializer(template);

                IllegalStateException error = assertThrows(
                        IllegalStateException.class,
                        initializer::initializeIndexes);

                assertTrue(error.getMessage().contains(
                        "Incompatible WP07 financial index"));

                Document existing = findIndex(
                        allocations, "uq_payout_payment_booking");

                assertNotNull(existing);
                assertNotEquals(Boolean.TRUE, existing.get("unique"));
                assertEquals(2, indexCount(allocations));

            } finally {
                client.getDatabase(databaseName).drop();
            }
        }
    }

    @Test
    void rejectsIncompatibleReportingIndexWithoutDeletingIt() {

        String databaseName =
                temporaryDatabaseName("wp07_payout_report_conflict_");

        try (MongoClient client =
                MongoClients.create(MONGO.getReplicaSetUrl())) {

            MongoTemplate template = template(client, databaseName);

            MongoCollection<Document> payouts = collection(
                    client, databaseName, "provider_payouts");

            try {
                String indexName = "currency_1_createdAt_-1__id_-1";

                Document incompatibleKey =
                        new Document("currency", 1)
                                .append("createdAt", 1)
                                .append("_id", -1);

                payouts.createIndex(
                        incompatibleKey,
                        new IndexOptions().name(indexName));

                PayoutIndexInitializer initializer =
                        new PayoutIndexInitializer(template);

                IllegalStateException error = assertThrows(
                        IllegalStateException.class,
                        initializer::initializeIndexes);

                assertTrue(error.getMessage().contains(indexName));

                Document existing = findIndex(payouts, indexName);

                assertNotNull(existing);
                assertEquals(
                        incompatibleKey,
                        existing.get("key", Document.class));

                assertEquals(3, indexCount(payouts));

            } finally {
                client.getDatabase(databaseName).drop();
            }
        }
    }

    private String temporaryDatabaseName(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "");
    }

    private MongoTemplate template(MongoClient client, String databaseName) {
        return new MongoTemplate(
                new SimpleMongoClientDatabaseFactory(client, databaseName));
    }

    private MongoCollection<Document> collection(
            MongoClient client,
            String databaseName,
            String collectionName) {

        return client.getDatabase(databaseName).getCollection(collectionName);
    }

    private Document allocation(
            String id,
            String payoutId,
            String paymentId,
            String bookingId) {

        return new Document("_id", id)
                .append("payoutId", payoutId)
                .append("paymentId", paymentId)
                .append("bookingId", bookingId);
    }

    private void assertUniqueIndex(
            MongoCollection<Document> collection,
            String indexName,
            Document expectedKey) {

        Document index = findIndex(collection, indexName);

        assertNotNull(index, "Missing unique index: " + indexName);
        assertEquals(expectedKey, index.get("key", Document.class));
        assertEquals(Boolean.TRUE, index.get("unique"));
        assertFalse(index.containsKey("partialFilterExpression"));
        assertFalse(index.containsKey("sparse"));
    }

    private Document findIndex(
            MongoCollection<Document> collection,
            String indexName) {

        List<Document> indexes = collection.listIndexes().into(new ArrayList<>());

        return indexes.stream()
                .filter(index -> indexName.equals(index.getString("name")))
                .findFirst()
                .orElse(null);
    }

    private int indexCount(MongoCollection<Document> collection) {
        return collection.listIndexes().into(new ArrayList<>()).size();
    }
}
