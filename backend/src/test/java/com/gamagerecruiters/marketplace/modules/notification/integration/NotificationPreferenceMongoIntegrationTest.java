package com.gamagerecruiters.marketplace.modules.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationPreference;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.UpdateNotificationPreferencesRequest;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationPreferenceRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationPreferenceService;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class NotificationPreferenceMongoIntegrationTest {

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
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
    private NotificationPreferenceRepository repository;

    @Autowired
    private NotificationPreferenceService preferenceService;

    @BeforeEach
    void cleanData() {
        mongoTemplate.remove(new Query(), NotificationPreference.class);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void uniqueUserIdIndexPreventsDuplicatePreferenceDocuments() {
        NotificationPreference first = new NotificationPreference();
        first.setUserId("user-unique");
        first.setEmailPreferences(Map.of(NotificationType.REVIEW_INVITATION.name(), true));
        first.setUpdatedAt(Instant.now());
        mongoTemplate.insert(first);

        NotificationPreference duplicate = new NotificationPreference();
        duplicate.setUserId("user-unique");
        duplicate.setEmailPreferences(Map.of(NotificationType.REVIEW_INVITATION.name(), false));
        duplicate.setUpdatedAt(Instant.now());

        assertThatThrownBy(() -> mongoTemplate.insert(duplicate))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void concurrentFirstTimeCreationKeepsOneDocumentAndPreservesBothUpdates() throws Exception {
        runConcurrentUpdates("user-first-create",
                Map.of(NotificationType.REVIEW_INVITATION.name(), true),
                Map.of(NotificationType.BOOKING_RESPONSE_REMINDER.name(), false));

        List<NotificationPreference> stored = mongoTemplate.find(
                Query.query(Criteria.where("userId").is("user-first-create")),
                NotificationPreference.class);
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).getVersion()).isGreaterThanOrEqualTo(1L);

        login("user-first-create");
        NotificationPreferencesResponse effective = preferenceService.getMyPreferences();
        assertThat(effective.preferences().get(NotificationType.REVIEW_INVITATION.name())).isTrue();
        assertThat(effective.preferences().get(NotificationType.BOOKING_RESPONSE_REMINDER.name())).isFalse();
    }

    @Test
    void optimisticLockingRejectsStaleVersionAndConcurrentUpdatesConverge() throws Exception {
        NotificationPreference initial = new NotificationPreference();
        initial.setUserId("user-optimistic");
        initial.setEmailPreferences(Map.of(NotificationType.REVIEW_INVITATION.name(), false));
        initial.setUpdatedAt(Instant.now());
        repository.save(initial);

        NotificationPreference staleA = repository.findByUserId("user-optimistic").orElseThrow();
        NotificationPreference staleB = repository.findByUserId("user-optimistic").orElseThrow();
        assertThat(staleA.getVersion()).isEqualTo(0L);

        staleA.setEmailPreferences(Map.of(NotificationType.REVIEW_INVITATION.name(), true));
        repository.save(staleA);

        staleB.setEmailPreferences(Map.of(NotificationType.BOOKING_RESPONSE_REMINDER.name(), false));
        assertThatThrownBy(() -> repository.save(staleB))
                .isInstanceOf(OptimisticLockingFailureException.class);

        runConcurrentUpdates("user-optimistic",
                Map.of(NotificationType.NEW_MESSAGE.name(), true),
                Map.of(NotificationType.BOOKING_RESPONSE_REMINDER.name(), false));

        List<NotificationPreference> stored = mongoTemplate.find(
                Query.query(Criteria.where("userId").is("user-optimistic")),
                NotificationPreference.class);
        assertThat(stored).hasSize(1);

        login("user-optimistic");
        NotificationPreferencesResponse effective = preferenceService.getMyPreferences();
        assertThat(effective.preferences().get(NotificationType.NEW_MESSAGE.name())).isTrue();
        assertThat(effective.preferences().get(NotificationType.BOOKING_RESPONSE_REMINDER.name())).isFalse();
    }

    private void runConcurrentUpdates(
            String userId,
            Map<String, Boolean> firstUpdate,
            Map<String, Boolean> secondUpdate
    ) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Map<String, Boolean> update : List.of(firstUpdate, secondUpdate)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    login(userId);
                    try {
                        preferenceService.updateMyPreferences(new UpdateNotificationPreferencesRequest(update));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void login(String userId) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", Role.CUSTOMER);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
