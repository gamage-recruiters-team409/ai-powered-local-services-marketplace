package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;


import com.gamagerecruiters.marketplace.modules.payment.initializer.PaymentIndexInitializer;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;

/**
 * Verifies Checkout expiry candidate filtering and cursor pagination
 * against an isolated local MongoDB database.
 */
class CheckoutExpiryCandidateMongoIntegrationTest {

    private static final String LOCAL_URI =
            "mongodb://127.0.0.1:27017";

    @Test
    void paginatesStringPaymentIdentifiers() {
        withDatabase((repository, collection) -> {
            collection.insertMany(List.of(
                    candidate("wp07-initial-003"),
                    candidate("wp07-initial-001"),
                    candidate("wp07-initial-002")));

            var page = PageRequest.of(0, 2);

            assertEquals(
                    List.of("wp07-initial-001", "wp07-initial-002"),
                    ids(repository.findCheckoutExpiryCandidates(page)));

            assertEquals(
                    List.of("wp07-initial-003"),
                    ids(repository.findCheckoutExpiryCandidatesAfter(
                            "wp07-initial-002", page)));

            assertTrue(repository.findCheckoutExpiryCandidatesAfter(
                    "wp07-initial-003", page).isEmpty());
        });
    }

    @Test
    void excludesPaymentsWithUnsafeFinancialState() {
        withDatabase((repository, collection) -> {
            collection.insertMany(List.of(
                    candidate("eligible"),
                    candidate("captured").append("status", "CAPTURED"),
                    candidate("failed").append("status", "FAILED"),
                    candidate("no-session").append("gatewayRef", null),
                    candidate("wrong-session").append("gatewayRef", "pi_test"),
                    candidate("intent").append(
                            "gatewayPaymentIntentId", "pi_test_1"),
                    candidate("paid").append(
                            "paidAt", new java.util.Date()),
                    candidate("checkout-token").append(
                            "checkoutReservationToken", "token"),
                    candidate("checkout-time").append(
                            "checkoutReservedAt", new java.util.Date()),
                    candidate("submitted").append(
                            "checkoutSubmissionStarted", true),
                    candidate("not-submitted").append(
                            "checkoutSubmissionStarted", false),
                    candidate("refund-token").append(
                            "refundReservationToken", "token"),
                    candidate("refund-time").append(
                            "refundReservedAt", new java.util.Date())));

            assertEquals(
                    List.of("eligible"),
                    ids(repository.findCheckoutExpiryCandidates(
                            PageRequest.of(0, 25))));
        });
    }

    @Test
    void paginatesObjectIdPaymentIdentifiers() {
        withDatabase((repository, collection) -> {
            ObjectId first = new ObjectId("000000000000000000000001");
            ObjectId second = new ObjectId("000000000000000000000002");

            collection.insertMany(List.of(
                    candidate(second),
                    candidate(first)));

            var page = PageRequest.of(0, 1);

            assertEquals(
                    List.of(first.toHexString()),
                    ids(repository.findCheckoutExpiryCandidates(page)));

            assertEquals(
                    List.of(second.toHexString()),
                    ids(repository.findCheckoutExpiryCandidatesAfter(
                            first, page)));
        });
    }

    @Test
    void paginatesMixedIdentifierTypesWithoutSkippingPayments() {
        withDatabase((repository, collection) -> {
            ObjectId legacyId =
                    new ObjectId("000000000000000000000001");

            collection.insertMany(List.of(
                    candidate(legacyId),
                    candidate("wp07-initial-001")));

            var page = PageRequest.of(0, 1);

            assertEquals(
                    List.of("wp07-initial-001"),
                    ids(repository.findCheckoutExpiryCandidates(page)));

            assertEquals(
                    List.of(legacyId.toHexString()),
                    ids(repository.findCheckoutExpiryCandidatesAfter(
                            "wp07-initial-001", page)));

            assertTrue(repository.findCheckoutExpiryCandidatesAfter(
                    legacyId, page).isEmpty());
        });
    }

    @Test
    void preservesDistinctBsonIdentifiersWithIdenticalText() {
        withDatabase((repository, collection) -> {
            String stringId = "000000000000000000000001";
            ObjectId objectId = new ObjectId(stringId);

            collection.insertMany(List.of(
                    candidate(stringId),
                    candidate(objectId)
                            .append("gatewayRef", "cs_test_object_id")));

            var page = PageRequest.of(0, 1);

            var first = repository.findCheckoutExpiryCandidates(page);

            assertEquals(1, first.size());
            assertInstanceOf(String.class, first.get(0).get("_id"));
            assertEquals(stringId, first.get(0).get("_id"));

            var second = repository.findCheckoutExpiryCandidatesAfter(
                    first.get(0).get("_id"), page);

            assertEquals(1, second.size());
            assertInstanceOf(ObjectId.class, second.get(0).get("_id"));
            assertEquals(objectId, second.get(0).get("_id"));

            assertTrue(repository.findCheckoutExpiryCandidatesAfter(
                    second.get(0).get("_id"), page).isEmpty());
        });
    }

    @Test
    void inspectsCheckoutExpiryContinuationExecutionPlan() {
        withDatabase((repository, collection) -> {
            var candidates = new java.util.ArrayList<Document>();

            for (int i = 0; i < 1000; i++) {
                candidates.add(candidate(String.format("payment-%04d", i)));
            }

            collection.insertMany(candidates);

            Document filter = Document.parse("""
                    {
                        "$expr": {
                            "$gt": [
                                "$_id",
                                { "$literal": "payment-0899" }
                            ]
                        },
                        "status": "INITIATED",
                        "gatewayRef": { "$regex": "^cs_" },
                        "gatewayPaymentIntentId": null,
                        "paidAt": null,
                        "checkoutReservationToken": null,
                        "checkoutReservedAt": null,
                        "checkoutSubmissionStarted": null,
                        "refundReservationToken": null,
                        "refundReservedAt": null
                    }
                    """);

            Document explanation = collection.find(filter)
                    .projection(new Document("_id", 1))
                    .sort(new Document("_id", 1))
                    .limit(25)
                    .explain(com.mongodb.ExplainVerbosity.EXECUTION_STATS);

            Document stats = explanation.get(
                    "executionStats", Document.class);

            Document planner = explanation.get(
                    "queryPlanner", Document.class);

            System.out.println("=== CHECKOUT EXPIRY QUERY PLAN ===");
            System.out.println("Winning plan: "
                    + planner.get("winningPlan"));
            System.out.println("Returned: " + stats.get("nReturned"));
            System.out.println("Keys examined: "
                    + stats.get("totalKeysExamined"));
            System.out.println("Documents examined: "
                    + stats.get("totalDocsExamined"));

            assertEquals(25, stats.getInteger("nReturned"));

            assertEquals(
                    "payment-0900",
                    repository.findCheckoutExpiryCandidatesAfter(
                            "payment-0899", PageRequest.of(0, 25))
                            .get(0).get("_id"));
        });
    }

    private Document candidate(Object id) {
        return new Document("_id", id)
                .append("status", "INITIATED")
                .append("gatewayRef", "cs_test_" + id)
                .append("bookingId", "booking-" + id)
                .append("customerId", "customer-test");
    }

    private List<String> ids(List<Document> payments) {
        return payments.stream()
                .map(payment -> payment.get("_id").toString())
                .toList();
    }

    /**
     * Uses only a uniquely named temporary local database.
     */
    private void withDatabase(
            BiConsumer<PaymentRepository,
                    MongoCollection<Document>> action) {

        String databaseName = "wp07_expiry_test_"
                + UUID.randomUUID().toString().replace("-", "");

        try (MongoClient client = MongoClients.create(LOCAL_URI)) {
            try {
                MongoTemplate template =
                        new MongoTemplate(client, databaseName);

                new PaymentIndexInitializer(template)
                        .initializeIndexes();

                PaymentRepository repository =
                        new MongoRepositoryFactory(template)
                                .getRepository(PaymentRepository.class);

                action.accept(
                        repository,
                        client.getDatabase(databaseName)
                                .getCollection("payments"));
            } finally {
                client.getDatabase(databaseName).drop();
            }
        }
    }
}