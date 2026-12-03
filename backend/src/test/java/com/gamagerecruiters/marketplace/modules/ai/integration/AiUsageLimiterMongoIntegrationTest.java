package com.gamagerecruiters.marketplace.modules.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.initializer.AiIndexInitializer;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiUsageRepository;
import com.gamagerecruiters.marketplace.modules.ai.service.AiUsageLimiter;
import com.mongodb.client.MongoCollection;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@ExtendWith(DockerRequiredCondition.class)
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class AiUsageLimiterMongoIntegrationTest {

    private static final String TEST_DATABASE = "ai_usage_it";
    private static final String FORBIDDEN_DATABASE = "marketplace";

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl(TEST_DATABASE);
        });
        // Set listing description limit to 5 for tests
        registry.add("app.ai.limits.listing-description.daily-per-user", () -> 5);
        registry.add("app.ai.limits.dispute-summary.daily-per-user", () -> 30);
    }

    @BeforeAll
    static void startContainer() {
        if (!mongoDBContainer.isRunning()) {
            mongoDBContainer.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private AiUsageRepository usageRepository;

    @Autowired
    private AiUsageLimiter limiter;

    @BeforeEach
    void resetDatabaseAndInitIndexes() {
        String dbName = mongoTemplate.getDb().getName();
        if (FORBIDDEN_DATABASE.equals(dbName)) {
            throw new IllegalStateException("Refusing to run: connected to database " + FORBIDDEN_DATABASE);
        }
        mongoTemplate.getCollection(AiIndexInitializer.AI_USAGE).drop();
        mongoTemplate.getCollection(AiIndexInitializer.AI_CACHE).drop();

        AiIndexInitializer.initUsageIndexes(mongoTemplate.getCollection(AiIndexInitializer.AI_USAGE));
        AiIndexInitializer.initCacheIndexes(mongoTemplate.getCollection(AiIndexInitializer.AI_CACHE));
    }

    @Test
    @DisplayName("20 parallel reserve() calls with limit 5: exactly 5 succeed and 15 fail")
    void shouldEnforceLimitUnderParallelLoad() throws Exception {
        String userId = "user-parallel-1";
        AiFeature feature = AiFeature.LISTING_DESCRIPTION_ASSISTANT; // Limit = 5
        int totalThreads = 20;

        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch readyLatch = new CountDownLatch(totalThreads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalThreads);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < totalThreads; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    limiter.reserve(userId, feature);
                    successCount.incrementAndGet();
                } catch (AiLimitReachedException ex) {
                    failureCount.incrementAndGet();
                } catch (Exception ex) {
                    // unexpected
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(10, TimeUnit.SECONDS);
        startLatch.countDown(); // fire simultaneously
        doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(5, successCount.get(), "Exactly 5 parallel requests must succeed");
        assertEquals(15, failureCount.get(), "Exactly 15 parallel requests must be rejected with AiLimitReachedException");
        assertEquals(0, limiter.getRemainingToday(userId, feature));
    }

    @Test
    @DisplayName("Release gives a unit back so the next reserve call succeeds")
    void shouldGiveUnitBackOnRelease() {
        String userId = "user-release-1";
        AiFeature feature = AiFeature.LISTING_DESCRIPTION_ASSISTANT;

        // Exhaust all 5 units
        AiUsageLimiter.AiUsageReservation lastReservation = null;
        for (int i = 0; i < 5; i++) {
            lastReservation = limiter.reserve(userId, feature);
            org.junit.jupiter.api.Assertions.assertNotNull(lastReservation);
        }

        // 6th call fails
        assertThrows(AiLimitReachedException.class, () -> limiter.reserve(userId, feature));
        assertEquals(0, limiter.getRemainingToday(userId, feature));

        // Release 1 unit (simulating failed generation)
        limiter.release(lastReservation);
        assertEquals(1, limiter.getRemainingToday(userId, feature));

        // Now next call succeeds
        org.junit.jupiter.api.Assertions.assertNotNull(limiter.reserve(userId, feature));
        assertEquals(0, limiter.getRemainingToday(userId, feature));
    }

    @Test
    @DisplayName("Two different users do not affect each other's quota")
    void shouldIsolateUsersFromEachOther() {
        String userA = "user-A";
        String userB = "user-B";
        AiFeature feature = AiFeature.LISTING_DESCRIPTION_ASSISTANT;

        // User A exhausts quota
        for (int i = 0; i < 5; i++) {
            org.junit.jupiter.api.Assertions.assertNotNull(limiter.reserve(userA, feature));
        }
        assertThrows(AiLimitReachedException.class, () -> limiter.reserve(userA, feature));
        assertEquals(0, limiter.getRemainingToday(userA, feature));

        // User B has their own independent 5 units
        assertEquals(5, limiter.getRemainingToday(userB, feature));
        for (int i = 0; i < 5; i++) {
            org.junit.jupiter.api.Assertions.assertNotNull(limiter.reserve(userB, feature));
        }
        assertThrows(AiLimitReachedException.class, () -> limiter.reserve(userB, feature));
        assertEquals(0, limiter.getRemainingToday(userB, feature));
    }

    @Test
    @DisplayName("F1: release targets the original reservation day even after midnight")
    void shouldReleaseOriginalDayAcrossMidnight() {
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.parse("2026-12-03T23:59:59Z"));
        java.time.Clock mutableClock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return now.get(); }
        };
        AiUsageLimiter timedLimiter = new AiUsageLimiter(mongoTemplate, usageRepository, 30, 5, mutableClock);

        AiUsageLimiter.AiUsageReservation dayD = timedLimiter.reserve("u-midnight", AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        now.set(java.time.Instant.parse("2026-12-04T00:00:05Z"));
        AiUsageLimiter.AiUsageReservation dayDPlus1 = timedLimiter.reserve("u-midnight", AiFeature.LISTING_DESCRIPTION_ASSISTANT);

        timedLimiter.release(dayD);

        var recD = usageRepository.findByUserIdAndFeatureIdAndDay("u-midnight", AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), "2026-12-03").orElseThrow();
        var recD1 = usageRepository.findByUserIdAndFeatureIdAndDay("u-midnight", AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), "2026-12-04").orElseThrow();
        assertEquals(0, recD.getCount());
        assertEquals(1, recD1.getCount());
        org.junit.jupiter.api.Assertions.assertNotNull(dayDPlus1);
    }

    @Test
    @DisplayName("Index initializer creates missing indexes and never drops existing ones")
    void shouldVerifyIndexInitializerBehavior() {
        MongoCollection<Document> usageCol = mongoTemplate.getCollection(AiIndexInitializer.AI_USAGE);
        MongoCollection<Document> cacheCol = mongoTemplate.getCollection(AiIndexInitializer.AI_CACHE);

        // Calling it again on an already-indexed collection does nothing and does not throw
        AiIndexInitializer.initUsageIndexes(usageCol);
        AiIndexInitializer.initCacheIndexes(cacheCol);

        List<String> usageIndexes = new ArrayList<>();
        usageCol.listIndexes().forEach(idx -> usageIndexes.add(idx.getString("name")));
        assertThat(usageIndexes).containsAll(AiIndexInitializer.EXPECTED_USAGE_INDEXES);

        List<String> cacheIndexes = new ArrayList<>();
        cacheCol.listIndexes().forEach(idx -> cacheIndexes.add(idx.getString("name")));
        assertThat(cacheIndexes).containsAll(AiIndexInitializer.EXPECTED_CACHE_INDEXES);
    }
}
