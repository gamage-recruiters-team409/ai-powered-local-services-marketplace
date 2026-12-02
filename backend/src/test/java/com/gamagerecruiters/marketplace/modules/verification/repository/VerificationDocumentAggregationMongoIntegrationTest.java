package com.gamagerecruiters.marketplace.modules.verification.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentStatus;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentType;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository.ProviderDocumentCount;

/**
 * R1: Exercises the real Spring Data @Aggregation pipeline and result mapping.
 *
 * Requires explicit opt-in and an explicitly supplied LOCAL MongoDB URI.
 * Normal Maven regression skips this test without opening a connection.
 * Uses a unique disposable database; never touches the shared Atlas database.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VerificationDocumentAggregationMongoIntegrationTest {

    private static final String PROVIDER_A = "r1-provider-a";
    private static final String PROVIDER_B = "r1-provider-b";
    private static final String PROVIDER_WITHOUT_DOCUMENTS = "r1-provider-empty";
    private static final String UNRELATED_PROVIDER = "r1-unrelated-provider";

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private VerificationDocumentRepository documentRepository;
    private String testDatabaseName;

    @BeforeAll
    void connectToLocalMongoDB() {
        Assumptions.assumeTrue(
                Boolean.getBoolean("wp02.verification.document-count.test.enabled"),
                "Real MongoDB aggregation verification requires explicit opt-in"
        );

        String uri = System.getProperty("wp02.verification.document-count.test.mongo-uri");
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException(
                    "Supply -Dwp02.verification.document-count.test.mongo-uri "
                            + "with a local MongoDB connection URI"
            );
        }

        // Never allow this test to connect to Atlas or another remote database.
        if (!uri.startsWith("mongodb://")) {
            throw new IllegalArgumentException(
                    "The aggregation integration test requires a local mongodb:// URI"
            );
        }
        ConnectionString connectionString = new ConnectionString(uri);
        List<String> hosts = connectionString.getHosts();
        if (hosts.size() != 1) {
            throw new IllegalArgumentException(
                    "The aggregation integration test requires one local MongoDB host"
            );
        }
        String host = hosts.get(0);
        if (!host.startsWith("127.0.0.1:")
                && !host.startsWith("localhost:")) {
            throw new IllegalArgumentException(
                    "Refusing to run aggregation tests against non-local MongoDB"
            );
        }

        testDatabaseName = "wp02_document_count_it_"
                + UUID.randomUUID().toString().replace("-", "");
        mongoClient = MongoClients.create(uri);
        mongoClient.getDatabase("admin").runCommand(new Document("ping", 1));

        mongoTemplate = new MongoTemplate(mongoClient, testDatabaseName);
        documentRepository = new MongoRepositoryFactory(mongoTemplate)
                .getRepository(VerificationDocumentRepository.class);
    }

    @BeforeEach
    void seedVerificationDocuments() {
        documentRepository.deleteAll();

        insertDocument("a-identity", PROVIDER_A);
        insertDocument("a-certificate", PROVIDER_A);
        insertDocument("b-identity", PROVIDER_B);

        // These documents must not affect the requested provider counts.
        insertDocument("unrelated-1", UNRELATED_PROVIDER);
        insertDocument("unrelated-2", UNRELATED_PROVIDER);
        insertDocument("unrelated-3", UNRELATED_PROVIDER);
    }

    @AfterAll
    void dropDisposableDatabase() {
        if (mongoClient != null) {
            try {
                if (testDatabaseName != null) {
                    mongoClient.getDatabase(testDatabaseName).drop();
                }
            } finally {
                mongoClient.close();
            }
        }
    }

    @Test
    @DisplayName("Grouped counts map correctly for multiple providers and exclude unrelated documents")
    void countsMultipleProvidersAndExcludesUnrelatedRecords() {
        Map<String, Long> counts = toCountMap(
                documentRepository.countGroupedByProviderIds(
                        List.of(PROVIDER_A, PROVIDER_B, PROVIDER_WITHOUT_DOCUMENTS)
                )
        );

        assertThat(counts)
                .containsOnlyKeys(PROVIDER_A, PROVIDER_B)
                .containsEntry(PROVIDER_A, 2L)
                .containsEntry(PROVIDER_B, 1L)
                .doesNotContainKey(PROVIDER_WITHOUT_DOCUMENTS)
                .doesNotContainKey(UNRELATED_PROVIDER);
    }

    @Test
    @DisplayName("Duplicate requested provider IDs do not inflate aggregated counts")
    void duplicateRequestedIdsDoNotInflateCounts() {
        Map<String, Long> counts = toCountMap(
                documentRepository.countGroupedByProviderIds(
                        List.of(PROVIDER_A, PROVIDER_A, PROVIDER_B)
                )
        );

        assertThat(counts)
                .containsOnlyKeys(PROVIDER_A, PROVIDER_B)
                .containsEntry(PROVIDER_A, 2L)
                .containsEntry(PROVIDER_B, 1L);
    }

    @Test
    @DisplayName("Providers with no documents produce no grouped rows")
    void providerWithoutDocumentsReturnsNoRows() {
        assertThat(documentRepository.countGroupedByProviderIds(
                List.of(PROVIDER_WITHOUT_DOCUMENTS)
        )).isEmpty();
    }

    @Test
    @DisplayName("Empty provider ID input returns no rows")
    void emptyProviderIdsReturnNoRows() {
        assertThat(documentRepository.countGroupedByProviderIds(List.of()))
                .isEmpty();
    }

    private void insertDocument(String id, String providerId) {
        VerificationDocument document = new VerificationDocument();
        document.setId(id);
        document.setProviderId(providerId);
        document.setDocumentType(VerificationDocumentType.CERTIFICATE);
        document.setStatus(VerificationDocumentStatus.SUBMITTED);
        document.setStorageKey("wp02-r1-test/" + id);
        document.setOriginalFileName(id + ".pdf");
        document.setUploadedAt(Instant.parse("2026-12-01T10:00:00Z"));
        documentRepository.save(document);
    }

    private Map<String, Long> toCountMap(List<ProviderDocumentCount> rows) {
        return rows.stream().collect(Collectors.toMap(
                ProviderDocumentCount::providerId,
                ProviderDocumentCount::documentCount
        ));
    }
}
