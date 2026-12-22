
package com.gamagerecruiters.marketplace.modules.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.web.server.ResponseStatusException;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileActivityStatus;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileModerationState;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileVisibilityStatus;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileModerationSummary;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProviderProfileModerationMongoIntegrationTest {

    private static final String PROFILE_ID = "wp02-moderation-profile";
    private static final String USER_ID = "wp02-provider-user";

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private ProviderProfileRepository profileRepository;
    private ProviderProfileModerationFacadeImpl facade;
    private String testDatabaseName;

    @BeforeAll
    void connectToLocalTestMongoDB() {

        // Real MongoDB tests must be explicitly enabled.
        // Normal Maven regression must not require local MongoDB.
        Assumptions.assumeTrue(
                Boolean.getBoolean("wp02.moderation.test.enabled"),
                "Real MongoDB moderation tests require explicit opt-in"
        );

        // The enabled test must receive an explicit local connection URI.
        String uri = System.getProperty("wp02.moderation.test.mongo-uri");

        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException(
                    "Set -Dwp02.moderation.test.mongo-uri to a local "
                            + "MongoDB connection when enabling these tests"
            );
        }

        /*
         * Safety guard: only a local, single-host MongoDB instance
         * may be used. Never run these destructive isolation tests
         * against MongoDB Atlas or a shared production database.
         */
        ConnectionString connectionString = new ConnectionString(uri);

        List<String> hosts = connectionString.getHosts();

        if (hosts.size() != 1) {
            throw new IllegalArgumentException(
                    "Moderation integration tests require one local MongoDB host"
            );
        }

        String host = hosts.get(0);

        if (!host.startsWith("127.0.0.1:")
                && !host.startsWith("localhost:")) {
            throw new IllegalArgumentException(
                    "Refusing to use a non-local MongoDB instance"
            );
        }

        testDatabaseName = "wp02_moderation_it_"
                + UUID.randomUUID().toString().replace("-", "");

        mongoClient = MongoClients.create(uri);

        // Fail clearly if the local test database is unavailable.
        mongoClient.getDatabase("admin")
                .runCommand(new Document("ping", 1));

        mongoTemplate = new MongoTemplate(
                mongoClient,
                testDatabaseName
        );

        profileRepository = new MongoRepositoryFactory(mongoTemplate)
                .getRepository(ProviderProfileRepository.class);

        facade = new ProviderProfileModerationFacadeImpl(
                profileRepository,
                mongoTemplate
        );
    }

    @BeforeEach
    void prepareIndependentTestData() {

        mongoTemplate.dropCollection(
                ProviderProfileModerationState.class
        );

        mongoTemplate.dropCollection(ProviderProfile.class);

        ProviderProfile profile = new ProviderProfile();

        profile.setId(PROFILE_ID);
        profile.setUserId(USER_ID);
        profile.setDisplayName("WP02 Test Provider");
        profile.setBio("Original provider biography");
        profile.setActivityStatus(
                ProviderProfileActivityStatus.ACTIVE
        );
        profile.setCategoryIds(List.of("category-a"));
        profile.setDistrict("Colombo");
        profile.setCity("Colombo");
        profile.setPayoutBankName("Test Bank");
        profile.setPayoutAccountHolderName("Test Provider");
        profile.setPayoutAccountNumberEncrypted(
                "encrypted-test-value"
        );
        profile.setCreatedAt(
                Instant.parse("2026-11-01T00:00:00Z")
        );

        profileRepository.save(profile);
    }

    @AfterAll
    void cleanUpTestDatabase() {
        if (mongoClient != null) {
            try {
                if (testDatabaseName != null) {
                    mongoClient.getDatabase(testDatabaseName)
                            .drop();
                }
            } finally {
                mongoClient.close();
            }
        }
    }

    private ProviderProfileModerationState persistedState() {
        return mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        );
    }

    private Document persistedProfileDocument() {
        return mongoTemplate
                .getCollection("provider_profiles")
                .find(new Document("_id", PROFILE_ID))
                .first();
    }

    private record Attempt(
            ProviderProfileModerationSummary result,
            int httpStatus
    ) {
        boolean succeeded() {
            return result != null;
        }

        boolean conflict() {
            return httpStatus == 409;
        }
    }

    private Attempt perform(
            Callable<ProviderProfileModerationSummary> operation
    ) throws Exception {
        try {
            return new Attempt(operation.call(), 0);
        } catch (ResponseStatusException exception) {
            return new Attempt(
                    null,
                    exception.getStatusCode().value()
            );
        }
    }

    /**
     * Starts two independent operations at approximately the same
     * time, exercising actual database concurrency.
     */
    private List<Attempt> runConcurrently(
            Callable<ProviderProfileModerationSummary> first,
            Callable<ProviderProfileModerationSummary> second
    ) throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);

        try {
            Future<Attempt> one = executor.submit(() -> {
                start.await(15, TimeUnit.SECONDS);
                return perform(first);
            });

            Future<Attempt> two = executor.submit(() -> {
                start.await(15, TimeUnit.SECONDS);
                return perform(second);
            });

            return List.of(
                    one.get(45, TimeUnit.SECONDS),
                    two.get(45, TimeUnit.SECONDS)
            );
        } finally {
            executor.shutdownNow();
        }
    }

    private void assertOneSuccessOneConflict(
            List<Attempt> attempts
    ) {
        assertThat(attempts).hasSize(2);

        assertThat(
                attempts.stream().filter(Attempt::succeeded).count()
        ).isEqualTo(1L);

        assertThat(
                attempts.stream().filter(Attempt::conflict).count()
        ).isEqualTo(1L);
    }

    /**
     * Real MongoTemplate subclass used only for the initial-insert
     * race. Both threads read the missing state before either
     * attempts the real MongoDB insert.
     *
     * No database operations are mocked.
     */
    private static class InitialReadBarrierMongoTemplate
            extends MongoTemplate {

        private final String targetProfileId;
        private final CyclicBarrier readBarrier =
                new CyclicBarrier(2);
        private final AtomicInteger readCount =
                new AtomicInteger();

        InitialReadBarrierMongoTemplate(
                MongoClient client,
                String databaseName,
                String targetProfileId
        ) {
            super(client, databaseName);
            this.targetProfileId = targetProfileId;
        }

        @Override
        public <T> T findById(
                Object id,
                Class<T> entityClass
        ) {
            T result = super.findById(id, entityClass);

            if (ProviderProfileModerationState.class
                    .equals(entityClass)
                    && targetProfileId.equals(id)
                    && readCount.incrementAndGet() <= 2) {

                try {
                    readBarrier.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();

                    throw new IllegalStateException(
                            "Initial moderation race interrupted",
                            exception
                    );
                } catch (Exception exception) {
                    throw new IllegalStateException(
                            "Initial moderation race synchronization failed",
                            exception
                    );
                }
            }

            return result;
        }
    }

    @Test
    @Timeout(60)
    void concurrentInitialHideAllowsExactlyOneSuccess()
            throws Exception {

        Document profileBefore = persistedProfileDocument();
        assertNotNull(profileBefore);

        InitialReadBarrierMongoTemplate racingTemplate =
                new InitialReadBarrierMongoTemplate(
                        mongoClient,
                        testDatabaseName,
                        PROFILE_ID
                );

        ProviderProfileModerationFacadeImpl racingFacade =
                new ProviderProfileModerationFacadeImpl(
                        profileRepository,
                        racingTemplate
                );

        List<Attempt> attempts = runConcurrently(
                () -> racingFacade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-a",
                        "First moderation report",
                        0
                ),
                () -> racingFacade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-b",
                        "Second moderation report",
                        0
                )
        );

        assertOneSuccessOneConflict(attempts);

        ProviderProfileModerationState state =
                persistedState();

        assertNotNull(state);

        assertThat(state.getVisibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.HIDDEN
                );

        assertThat(state.getModerationRevision())
                .isEqualTo(1L);

        assertThat(state.getLastModeratorId())
                .isIn("moderator-a", "moderator-b");

        assertThat(persistedProfileDocument())
                .isEqualTo(profileBefore);
    }

    @Test
    @Timeout(60)
    void concurrentHidesAtExistingRevisionAllowOneUpdate()
            throws Exception {

        facade.hideProfileForModeration(
                PROFILE_ID,
                "moderator-initial",
                "Initial hide",
                0
        );

        facade.restoreProfileForModeration(
                PROFILE_ID,
                "moderator-appeal",
                "Restored for testing",
                1
        );

        // Current state: VISIBLE, revision 2.
        List<Attempt> attempts = runConcurrently(
                () -> facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-a",
                        "Concurrent hide A",
                        2
                ),
                () -> facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-b",
                        "Concurrent hide B",
                        2
                )
        );

        assertOneSuccessOneConflict(attempts);

        ProviderProfileModerationState state =
                persistedState();

        assertNotNull(state);

        assertThat(state.getVisibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.HIDDEN
                );

        assertThat(state.getModerationRevision())
                .isEqualTo(3L);
    }

    @Test
    @Timeout(60)
    void concurrentRestoresAllowExactlyOneSuccess()
            throws Exception {

        facade.hideProfileForModeration(
                PROFILE_ID,
                "moderator-initial",
                "Initial hide",
                0
        );

        // Current state: HIDDEN, revision 1.
        List<Attempt> attempts = runConcurrently(
                () -> facade.restoreProfileForModeration(
                        PROFILE_ID,
                        "moderator-a",
                        "Appeal A",
                        1
                ),
                () -> facade.restoreProfileForModeration(
                        PROFILE_ID,
                        "moderator-b",
                        "Appeal B",
                        1
                )
        );

        assertOneSuccessOneConflict(attempts);

        ProviderProfileModerationState state =
                persistedState();

        assertNotNull(state);

        assertThat(state.getVisibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.VISIBLE
                );

        assertThat(state.getModerationRevision())
                .isEqualTo(2L);
    }

    @Test
    void hideAndRestorePersistCorrectStateAndModeratorMetadata() {

        Document profileBefore = persistedProfileDocument();
        assertNotNull(profileBefore);

        ProviderProfileModerationSummary hidden =
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-hide",
                        "Verified moderation report",
                        0
                );

        assertThat(hidden.visibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.HIDDEN
                );

        assertThat(hidden.moderationRevision())
                .isEqualTo(1L);

        ProviderProfileModerationState hiddenState =
                persistedState();

        assertNotNull(hiddenState);

        assertThat(hiddenState.getLastModeratorId())
                .isEqualTo("moderator-hide");

        assertThat(hiddenState.getLastReason())
                .isEqualTo("Verified moderation report");

        assertThat(hiddenState.getLastModeratedAt())
                .isNotNull();

        assertThat(facade.isProfilePubliclyVisible(PROFILE_ID))
                .isFalse();

        assertThat(facade.isProviderPubliclyVisible(USER_ID))
                .isFalse();

        ProviderProfileModerationSummary restored =
                facade.restoreProfileForModeration(
                        PROFILE_ID,
                        "moderator-restore",
                        "Appeal accepted",
                        1
                );

        assertThat(restored.visibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.VISIBLE
                );

        assertThat(restored.moderationRevision())
                .isEqualTo(2L);

        ProviderProfileModerationState restoredState =
                persistedState();

        assertNotNull(restoredState);

        assertThat(restoredState.getLastModeratorId())
                .isEqualTo("moderator-restore");

        assertThat(restoredState.getLastReason())
                .isEqualTo("Appeal accepted");

        assertThat(restoredState.getLastModeratedAt())
                .isNotNull();

        assertThat(facade.isProfilePubliclyVisible(PROFILE_ID))
                .isTrue();

        // Moderation must not modify the original profile document.
        assertThat(persistedProfileDocument())
                .isEqualTo(profileBefore);
    }

    @Test
    void moderationVisibilitySurvivesNewFacadeAndProfileEdit() {

        facade.hideProfileForModeration(
                PROFILE_ID,
                "moderator-hide",
                "Hide for investigation",
                0
        );

        ProviderProfileModerationFacadeImpl secondFacade =
                new ProviderProfileModerationFacadeImpl(
                        profileRepository,
                        mongoTemplate
                );

        assertThat(secondFacade.isProfilePubliclyVisible(PROFILE_ID))
                .isFalse();

        assertThat(secondFacade
                .getProfileForModeration(PROFILE_ID)
                .moderationRevision())
                .isEqualTo(1L);

        // Ordinary provider edits must not unhide a moderated profile.
        ProviderProfile profile = profileRepository
                .findById(PROFILE_ID)
                .orElseThrow();

        profile.setBio("Updated provider biography");
        profileRepository.save(profile);

        assertThat(secondFacade.isProfilePubliclyVisible(PROFILE_ID))
                .isFalse();

        assertThat(secondFacade.isProviderPubliclyVisible(USER_ID))
                .isFalse();

        ProviderProfile savedProfile = profileRepository
                .findById(PROFILE_ID)
                .orElseThrow();

        assertThat(savedProfile.getBio())
                .isEqualTo("Updated provider biography");

        assertThat(savedProfile.getActivityStatus())
                .isEqualTo(ProviderProfileActivityStatus.ACTIVE);

        ProviderProfileModerationState state =
                persistedState();

        assertNotNull(state);

        assertThat(state.getVisibilityStatus())
                .isEqualTo(
                        ProviderProfileVisibilityStatus.HIDDEN
                );

        assertThat(state.getModerationRevision())
                .isEqualTo(1L);
    }
}
