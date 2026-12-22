package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.testcontainers.containers.MongoDBContainer;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutHistoryResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutHistoryService;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

/**
 * Verifies provider-scoped payout history queries and financial
 * summaries against real MongoDB records.
 *
 * Each test uses an isolated temporary database.
 */
@Tag("integration")
class ProviderPayoutHistoryMongoIntegrationTest {

    private static final String PROVIDER_ID = "history-provider-1";
    private static final String OTHER_PROVIDER_ID = "history-provider-2";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static MongoDBContainer mongo;
    private static String mongoUri;

    private MongoClient client;
    private String databaseName;

    private MongoCollection<Document> payouts;

    private ProviderProfileRepository providerProfiles;

    private ProviderPayoutHistoryService service;

    @BeforeAll
    static void startMongo() {

        mongoUri = System.getProperty("wp07.test.mongo.uri");

        if (mongoUri != null && !mongoUri.isBlank()) {

            if (!"mongodb://127.0.0.1:27018/?replicaSet=wp07test"
                    .equals(mongoUri)) {

                throw new IllegalArgumentException(
                        "Explicit history test URI must target "
                                + "the local wp07test replica set");
            }

            return;
        }

        boolean skipDocker = Boolean.getBoolean("SKIP_DOCKER_TESTS")
                || "true".equalsIgnoreCase(
                        System.getenv("SKIP_DOCKER_TESTS"));

        Assumptions.assumeFalse(
                skipDocker,
                "Docker tests disabled and no local MongoDB URI supplied");

        mongo = new MongoDBContainer("mongo:7.0");
        mongo.start();

        mongoUri = mongo.getReplicaSetUrl();
    }

    @AfterAll
    static void stopMongo() {

        if (mongo != null) {
            mongo.stop();
        }
    }

    @BeforeEach
    void setUp() {

        databaseName = "wp07_payout_history_test_"
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(mongoUri);

        MongoTemplate template = new MongoTemplate(client, databaseName);

        template.createCollection("provider_payouts");

        payouts = client.getDatabase(databaseName)
                .getCollection("provider_payouts");

        providerProfiles = mock(ProviderProfileRepository.class);

        /*
         * Resolve the actual profile type from the repository contract.
         * The history service only requires proof that the profile exists.
         */
        when(providerProfiles.findByUserId(PROVIDER_ID))
                .thenAnswer(invocation -> existingProviderProfile());

        service = new ProviderPayoutHistoryService(
                template,
                providerProfiles);
    }

    private Optional<?> existingProviderProfile() throws Exception {

        java.lang.reflect.Method method = ProviderProfileRepository.class.getMethod(
                "findByUserId", String.class);

        java.lang.reflect.ParameterizedType returnType = (java.lang.reflect.ParameterizedType) method
                .getGenericReturnType();

        Class<?> profileType = (Class<?>) returnType.getActualTypeArguments()[0];

        return Optional.of(mock(profileType));
    }

    @AfterEach
    void tearDown() {

        if (client != null) {

            try {
                if (databaseName != null
                        && databaseName.startsWith(
                                "wp07_payout_history_test_")) {

                    client.getDatabase(databaseName).drop();
                }
            } finally {
                client.close();
            }
        }
    }

    @Test
    void returnsEmptyHistoryWithZeroFinancialSummary() {

        ProviderPayoutHistoryResponse response = history(null, null, null, null, 0, 10);

        assertEquals("LKR", response.currency());
        assertTrue(response.content().isEmpty());
        assertEquals(0L, response.totalElements());
        assertEquals(0, response.totalPages());

        assertEquals(
                new BigDecimal("0.00"),
                response.summary().totalPaidAmount());

        assertEquals(0L, response.summary().pendingCount());
        assertEquals(0L, response.summary().processingCount());
        assertEquals(0L, response.summary().failedCount());
    }

    @Test
    void excludesOtherProvidersFromHistoryAndSummary() {

        insert("own-paid", PROVIDER_ID,
                "5000.25", PayoutStatus.PAID, FROM);

        insert("other-paid", OTHER_PROVIDER_ID,
                "90000.00", PayoutStatus.PAID, FROM);

        insert("other-failed", OTHER_PROVIDER_ID,
                "10000.00", PayoutStatus.FAILED, FROM);

        ProviderPayoutHistoryResponse response = history(null, null, null, null, 0, 10);

        assertEquals(1L, response.totalElements());
        assertEquals(1, response.content().size());

        assertEquals(
                "own-paid",
                response.content().get(0).id());

        assertEquals(
                new BigDecimal("5000.25"),
                response.summary().totalPaidAmount());

        assertEquals(0L, response.summary().failedCount());
    }

    @Test
    void calculatesExactPaidTotalAcrossAllPages() {

        insert("paid-1", PROVIDER_ID,
                "5000.10", PayoutStatus.PAID, FROM);

        insert("paid-2", PROVIDER_ID,
                "7500.20", PayoutStatus.PAID, FROM.plusSeconds(1));

        insert("pending-1", PROVIDER_ID,
                "8000.00", PayoutStatus.PENDING, FROM.plusSeconds(2));

        insert("processing-1", PROVIDER_ID,
                "9000.00", PayoutStatus.PROCESSING, FROM.plusSeconds(3));

        insert("failed-1", PROVIDER_ID,
                "10000.00", PayoutStatus.FAILED, FROM.plusSeconds(4));

        ProviderPayoutHistoryResponse response = history(null, null, null, null, 0, 2);

        assertEquals(5L, response.totalElements());
        assertEquals(3, response.totalPages());
        assertEquals(2, response.content().size());

        assertEquals(
                new BigDecimal("12500.30"),
                response.summary().totalPaidAmount());

        assertEquals(1L, response.summary().pendingCount());
        assertEquals(1L, response.summary().processingCount());
        assertEquals(1L, response.summary().failedCount());

        assertEquals(
                2L,
                response.summary().inReviewOrProcessingCount());

        ProviderPayoutHistoryResponse secondPage = history(null, null, null, null, 1, 2);

        assertEquals(response.summary(), secondPage.summary());
    }

    @Test
    void filtersHistoryAndSummaryByStatus() {

        insert("paid-1", PROVIDER_ID,
                "5000.00", PayoutStatus.PAID, FROM);

        insert("pending-1", PROVIDER_ID,
                "6000.00", PayoutStatus.PENDING, FROM);

        insert("failed-1", PROVIDER_ID,
                "7000.00", PayoutStatus.FAILED, FROM);

        ProviderPayoutHistoryResponse response = history(null, PayoutStatus.PENDING,
                null, null, 0, 10);

        assertEquals(1L, response.totalElements());
        assertEquals("pending-1", response.content().get(0).id());

        assertEquals(1L, response.summary().pendingCount());
        assertEquals(0L, response.summary().processingCount());
        assertEquals(0L, response.summary().failedCount());

        assertEquals(
                new BigDecimal("0.00"),
                response.summary().totalPaidAmount());
    }

    @Test
    void appliesInclusiveStartAndExclusiveEndDateBoundaries() {

        insert("before-period", PROVIDER_ID,
                "1000.00", PayoutStatus.PAID, FROM.minusSeconds(1));

        insert("start-boundary", PROVIDER_ID,
                "5000.00", PayoutStatus.PAID, FROM);

        insert("inside-period", PROVIDER_ID,
                "6000.00", PayoutStatus.PAID, TO.minusSeconds(1));

        insert("end-boundary", PROVIDER_ID,
                "9000.00", PayoutStatus.PAID, TO);

        ProviderPayoutHistoryResponse response = history(null, null, FROM, TO, 0, 10);

        assertEquals(2L, response.totalElements());

        assertEquals(
                new BigDecimal("11000.00"),
                response.summary().totalPaidAmount());

        assertEquals(
                "inside-period",
                response.content().get(0).id());

        assertEquals(
                "start-boundary",
                response.content().get(1).id());
    }

    @Test
    void supportsCaseInsensitiveLiteralStringIdSearch() {

        insert("PAYOUT-ABC-123", PROVIDER_ID,
                "5000.00", PayoutStatus.PAID, FROM);

        insert("PAYOUT-XYZ-456", PROVIDER_ID,
                "6000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history("abc-123", null, null, null, 0, 10);

        assertEquals(1L, response.totalElements());

        assertEquals(
                "PAYOUT-ABC-123",
                response.content().get(0).id());
    }

    @Test
    void treatsRegexSpecialCharactersAsLiteralSearchText() {

        insert("payout-[abc].*", PROVIDER_ID,
                "5000.00", PayoutStatus.PAID, FROM);

        insert("payout-unrelated", PROVIDER_ID,
                "6000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history("[abc].*", null, null, null, 0, 10);

        assertEquals(1L, response.totalElements());

        assertEquals(
                "payout-[abc].*",
                response.content().get(0).id());
    }

    @Test
    void supportsExactObjectIdSearch() {

        ObjectId payoutId = new ObjectId();

        insert(payoutId, PROVIDER_ID,
                "7500.50", PayoutStatus.PAID, FROM);

        insert(new ObjectId(), PROVIDER_ID,
                "8000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history(payoutId.toHexString(),
                null, null, null, 0, 10);

        assertEquals(1L, response.totalElements());

        assertEquals(
                payoutId.toHexString(),
                response.content().get(0).id());
    }

    @Test
    void supportsPartialObjectIdSearch() {

        ObjectId payoutId = new ObjectId("6b07fa1da1c0e744d14dae4e");

        insert(payoutId, PROVIDER_ID,
                "7500.50", PayoutStatus.PAID, FROM);

        insert(new ObjectId("6b07fa1da1c0e744d14dae4f"),
                PROVIDER_ID,
                "8000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history("d14dae4e", null, null, null, 0, 10);

        assertEquals(1L, response.totalElements());

        assertEquals(
                payoutId.toHexString(),
                response.content().get(0).id());
    }

    @Test
    void usesDeterministicSortingForEqualRequestDates() {

        insert("payout-a", PROVIDER_ID,
                "5000.00", PayoutStatus.PENDING, FROM);

        insert("payout-c", PROVIDER_ID,
                "6000.00", PayoutStatus.PENDING, FROM);

        insert("payout-b", PROVIDER_ID,
                "7000.00", PayoutStatus.PENDING, FROM);

        ProviderPayoutHistoryResponse firstPage = history(null, null, null, null, 0, 2);

        ProviderPayoutHistoryResponse secondPage = history(null, null, null, null, 1, 2);

        assertEquals("payout-c", firstPage.content().get(0).id());
        assertEquals("payout-b", firstPage.content().get(1).id());
        assertEquals("payout-a", secondPage.content().get(0).id());
    }

    @Test
    void combinesOwnershipSearchStatusAndDateFilters() {

        insert("matching-paid", PROVIDER_ID,
                "5000.25", PayoutStatus.PAID, FROM);

        insert("matching-pending", PROVIDER_ID,
                "6000.00", PayoutStatus.PENDING, FROM);

        insert("matching-outside", PROVIDER_ID,
                "7000.00", PayoutStatus.PAID, TO);

        insert("matching-other", OTHER_PROVIDER_ID,
                "8000.00", PayoutStatus.PAID, FROM);

        insert("unrelated-paid", PROVIDER_ID,
                "9000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history("matching", PayoutStatus.PAID,
                FROM, TO, 0, 10);

        assertEquals(1L, response.totalElements());

        assertEquals(
                "matching-paid",
                response.content().get(0).id());

        assertEquals(
                new BigDecimal("5000.25"),
                response.summary().totalPaidAmount());
    }

    @Test
    void returnsEmptyContentForPageBeyondAvailableRecords() {

        insert("paid-1", PROVIDER_ID,
                "5000.00", PayoutStatus.PAID, FROM);

        ProviderPayoutHistoryResponse response = history(null, null, null, null, 5, 10);

        assertTrue(response.content().isEmpty());
        assertEquals(1L, response.totalElements());
        assertEquals(1, response.totalPages());
        assertEquals(5, response.page());

        assertEquals(
                new BigDecimal("5000.00"),
                response.summary().totalPaidAmount());
    }

    @Test
    void rejectsInvalidPagination() {

        assertThrows(ApiException.class,
                () -> history(null, null, null, null, -1, 10));

        assertThrows(ApiException.class,
                () -> history(null, null, null, null, 0, 0));

        assertThrows(ApiException.class,
                () -> history(null, null, null, null, 0, 101));
    }

    @Test
    void acceptsPaginationBelowMaximumOffset() {

        ProviderPayoutHistoryResponse response =
                history(null, null, null, null, 99_999, 1);

        assertTrue(response.content().isEmpty());
        assertEquals(99_999, response.page());
    }

    @Test
    void acceptsPaginationAtMaximumOffset() {

        ProviderPayoutHistoryResponse response =
                history(null, null, null, null, 100_000, 1);

        assertTrue(response.content().isEmpty());
        assertEquals(100_000, response.page());
    }

    @Test
    void rejectsPaginationAboveMaximumOffset() {

        ApiException exception = assertThrows(
                ApiException.class,
                () -> history(null, null, null, null, 100_001, 1));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }

    @Test
    void validatesMaximumOffsetAcrossDifferentPageSizes() {

        ProviderPayoutHistoryResponse response =
                history(null, null, null, null, 1_000, 100);

        assertTrue(response.content().isEmpty());
        assertEquals(1_000, response.page());

        ApiException exception = assertThrows(
                ApiException.class,
                () -> history(null, null, null, null, 1_001, 100));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }

    @Test
    void rejectsPaginationOffsetWithoutIntegerOverflow() {

        ApiException exception = assertThrows(
                ApiException.class,
                () -> history(null, null, null, null,
                        Integer.MAX_VALUE, 100));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }

    @Test
    void rejectsInvalidDateRange() {

        assertThrows(ApiException.class,
                () -> history(null, null, TO, FROM, 0, 10));

        assertThrows(ApiException.class,
                () -> history(null, null, FROM, FROM, 0, 10));
    }

    @Test
    void rejectsExcessivelyLongSearch() {

        assertThrows(ApiException.class,
                () -> history("x".repeat(129),
                        null, null, null, 0, 10));
    }

    @Test
    void rejectsUnauthenticatedHistoryAccess() {

        ApiException exception = assertThrows(
                ApiException.class,
                () -> service.getHistory(
                        null, null, null, null, null, 0, 10));

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exception.getStatus());
    }

    @Test
    void rejectsProviderWithoutProfile() {

        when(providerProfiles.findByUserId(OTHER_PROVIDER_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                ApiException.class,
                () -> service.getHistory(
                        OTHER_PROVIDER_ID,
                        null, null, null, null, 0, 10));
    }

    @Test
    void historyQueriesDoNotModifyPersistedPayoutRecords() {

        insert("paid-1", PROVIDER_ID,
                "5000.25", PayoutStatus.PAID, FROM);

        insert("pending-1", PROVIDER_ID,
                "7500.00", PayoutStatus.PENDING, FROM);

        List<Document> before = payouts.find()
                .sort(new Document("_id", 1))
                .into(new java.util.ArrayList<>());

        history(null, null, null, null, 0, 10);

        history("paid", PayoutStatus.PAID,
                FROM, TO, 0, 10);

        List<Document> after = payouts.find()
                .sort(new Document("_id", 1))
                .into(new java.util.ArrayList<>());

        assertEquals(before, after);
    }

    private ProviderPayoutHistoryResponse history(
            String search,
            PayoutStatus status,
            Instant from,
            Instant to,
            int page,
            int size) {

        return service.getHistory(
                PROVIDER_ID,
                search,
                status,
                from,
                to,
                page,
                size);
    }

    /**
     * Inserts a historical payout fixture using its persisted
     * MongoDB representation, including Decimal128 amounts.
     */
    private void insert(
            Object id,
            String providerId,
            String amount,
            PayoutStatus status,
            Instant createdAt) {

        Document document = new Document("_id", id)
                .append("requestKey", UUID.randomUUID().toString())
                .append("providerId", providerId)
                .append("currency", "LKR")
                .append("amount",
                        new Decimal128(new BigDecimal(amount)))
                .append("status", status.name())
                .append("createdAt", Date.from(createdAt))
                .append("updatedAt", Date.from(createdAt))
                .append("version", 0L);

        if (status != PayoutStatus.PENDING) {
            document.append("processedBy", "test-finance-admin");
        }

        if (status == PayoutStatus.PAID) {

            document.append("paidAt", Date.from(createdAt));

            document.append(
                    "transferReference",
                    "test-transfer-" + UUID.randomUUID());
        }

        if (status == PayoutStatus.FAILED) {

            document.append(
                    "failureReason",
                    "Test transfer failure");
        }

        payouts.insertOne(document);
    }
}