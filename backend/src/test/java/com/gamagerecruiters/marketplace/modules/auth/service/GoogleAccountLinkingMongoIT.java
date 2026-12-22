package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.GoogleAuthRequest;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleIdTokenVerifier.GoogleIdentity;
import com.mongodb.client.MongoClients;

/**
 * Real-MongoDB integration tests for atomic Google account linking (F2).
 *
 * <p>Requires Docker (Testcontainers MongoDB). Skips cleanly via {@link Assumptions}
 * when Docker is unavailable. Uses a dedicated throwaway database, never {@code marketplace}.
 */
class GoogleAccountLinkingMongoIT {

    private static MongoDBContainer mongoContainer;
    private static MongoTemplate mongoTemplate;
    private static final String TEST_DB = "gs_test_linking";

    private UserRepository userRepository;
    private AuthTokenRepository authTokenRepository;
    private TokenService tokenService;
    private GoogleIdTokenVerifier verifier;
    private GoogleAuthServiceImpl service;

    @BeforeAll
    static void startMongo() {
        Assumptions.assumeTrue(
                DockerClientFactory.instance().isDockerAvailable(),
                "Docker is not available; skipping real-MongoDB integration tests"
        );
        mongoContainer = new MongoDBContainer("mongo:7");
        mongoContainer.start();
        mongoTemplate = new MongoTemplate(
                new SimpleMongoClientDatabaseFactory(
                        MongoClients.create(mongoContainer.getConnectionString()),
                        TEST_DB
                )
        );
    }

    @AfterAll
    static void stopMongo() {
        if (mongoTemplate != null) {
            mongoTemplate.getDb().drop();
        }
        if (mongoContainer != null) {
            mongoContainer.stop();
        }
    }

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(User.class);
        userRepository = mock(UserRepository.class);
        authTokenRepository = mock(AuthTokenRepository.class);
        tokenService = mock(TokenService.class);
        verifier = mock(GoogleIdTokenVerifier.class);

        when(tokenService.generateAccessToken(any(), any(), any())).thenReturn("access-tok");
        when(tokenService.generateRefreshToken()).thenReturn("refresh-tok");
        when(tokenService.hashToken(any())).thenReturn("hashed-tok");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(userRepository.findByGoogleId(any())).thenAnswer(inv -> {
            String sub = inv.getArgument(0);
            return java.util.Optional.ofNullable(
                    mongoTemplate.findOne(
                            org.springframework.data.mongodb.core.query.Query.query(
                                    org.springframework.data.mongodb.core.query.Criteria.where("googleId").is(sub)
                            ),
                            User.class
                    )
            );
        });
        when(userRepository.findByEmail(any())).thenAnswer(inv -> {
            String email = inv.getArgument(0);
            return java.util.Optional.ofNullable(
                    mongoTemplate.findOne(
                            org.springframework.data.mongodb.core.query.Query.query(
                                    org.springframework.data.mongodb.core.query.Criteria.where("email").is(email)
                            ),
                            User.class
                    )
            );
        });
        when(userRepository.findById(any())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return java.util.Optional.ofNullable(mongoTemplate.findById(id, User.class));
        });

        service = new GoogleAuthServiceImpl(
                userRepository,
                authTokenRepository,
                tokenService,
                verifier,
                mongoTemplate,
                "client-id",
                15
        );
    }

    @Test
    void concurrentLinkingWithDifferentSubjects_exactlyOneSucceeds() throws Exception {
        for (int round = 0; round < 10; round++) {
            mongoTemplate.dropCollection(User.class);
            User user = new User();
            user.setId("u-" + round);
            user.setEmail("race" + round + "@gmail.com");
            user.setName("Race User");
            user.setRole(Role.CUSTOMER);
            user.setStatus(UserStatus.ACTIVE);
            user.setEmailVerified(true);
            user.setPasswordHash("hashed-pw");
            user.setCreatedAt(Instant.now());
            mongoTemplate.insert(user);

            when(verifier.verify(eq("tok-a"), eq("client-id")))
                    .thenReturn(new GoogleIdentity("sub-a-" + round, user.getEmail(), true, "Race User", null, null));
            when(verifier.verify(eq("tok-b"), eq("client-id")))
                    .thenReturn(new GoogleIdentity("sub-b-" + round, user.getEmail(), true, "Race User", null, null));

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);

            List<Future<String>> futures = new ArrayList<>();
            for (String tok : List.of("tok-a", "tok-b")) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        service.authenticate(new GoogleAuthRequest(tok, null, null, null));
                        return "OK:" + tok;
                    } catch (ResourceConflictException ex) {
                        return "CONFLICT";
                    }
                }));
            }
            ready.await();
            go.countDown();

            String r1 = futures.get(0).get();
            String r2 = futures.get(1).get();
            pool.shutdown();

            int okCount = (r1.startsWith("OK:") ? 1 : 0) + (r2.startsWith("OK:") ? 1 : 0);
            int conflictCount = ("CONFLICT".equals(r1) ? 1 : 0) + ("CONFLICT".equals(r2) ? 1 : 0);
            assertEquals(1, okCount);
            assertEquals(1, conflictCount);

            User stored = mongoTemplate.findById(user.getId(), User.class);
            assertNotNull(stored);
            String winner = r1.startsWith("OK:") ? r1 : r2;
            String winnerToken = winner.substring("OK:".length());
            String expectedGoogleId = "tok-a".equals(winnerToken)
                    ? "sub-a-" + round
                    : "sub-b-" + round;
            assertEquals(expectedGoogleId, stored.getGoogleId());
            assertEquals("hashed-pw", stored.getPasswordHash());
        }
    }

    @Test
    void concurrentLinkingWithSameSubject_isIdempotent() throws Exception {
        User user = new User();
        user.setId("u-idem");
        user.setEmail("idem@gmail.com");
        user.setName("Idem User");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok-same"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-same", "idem@gmail.com", true, "Idem User", null, null));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);

        List<Future<AuthResponse>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.authenticate(new GoogleAuthRequest("tok-same", null, null, null));
            }));
        }
        ready.await();
        go.countDown();

        assertNotNull(futures.get(0).get());
        assertNotNull(futures.get(1).get());
        pool.shutdown();

        User stored = mongoTemplate.findById("u-idem", User.class);
        assertEquals("sub-same", stored.getGoogleId());
    }

    @Test
    void statusChangeBetweenReadAndUpdate_failsWithStatusErrorAndDoesNotLink() {
        User user = new User();
        user.setId("u-susp");
        user.setEmail("susp@gmail.com");
        user.setName("Susp User");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok-susp"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-susp", "susp@gmail.com", true, "Susp User", null, null));

        when(userRepository.findByEmail("susp@gmail.com")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-susp", User.class);
            // Concurrent suspension before findAndModify runs
            mongoTemplate.updateFirst(
                    org.springframework.data.mongodb.core.query.Query.query(
                            org.springframework.data.mongodb.core.query.Criteria.where("_id").is("u-susp")
                    ),
                    new org.springframework.data.mongodb.core.query.Update().set("status", UserStatus.SUSPENDED),
                    User.class
            );
            return java.util.Optional.ofNullable(read);
        });

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("tok-susp", null, null, null))
        );
        assertTrue(ex.getMessage().toLowerCase().contains("suspended"));

        User stored = mongoTemplate.findById("u-susp", User.class);
        assertNull(stored.getGoogleId());
        assertEquals(UserStatus.SUSPENDED, stored.getStatus());
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    void concurrentPasswordChangeDuringVerifiedLinking_preservesNewPasswordHash() {
        User user = new User();
        user.setId("u-pw");
        user.setEmail("pw@gmail.com");
        user.setName("PW User");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setPasswordHash("old-hash");
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok-pw"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-pw", "pw@gmail.com", true, "PW User", null, null));

        when(userRepository.findByEmail("pw@gmail.com")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-pw", User.class);
            mongoTemplate.updateFirst(
                    org.springframework.data.mongodb.core.query.Query.query(
                            org.springframework.data.mongodb.core.query.Criteria.where("_id").is("u-pw")
                    ),
                    new org.springframework.data.mongodb.core.query.Update().set("passwordHash", "new-hash"),
                    User.class
            );
            return java.util.Optional.ofNullable(read);
        });

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("tok-pw", null, null, null));
        assertNotNull(resp);

        User stored = mongoTemplate.findById("u-pw", User.class);
        assertEquals("sub-pw", stored.getGoogleId());
        assertEquals("new-hash", stored.getPasswordHash());
    }

    @Test
    void unverifiedPremiseChangedBetweenReadAndUpdate_handledByBoundedReread() {
        User user = new User();
        user.setId("u-unv");
        user.setEmail("unv@gmail.com");
        user.setName("Unv User");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.PENDING_VERIFICATION);
        user.setEmailVerified(false);
        user.setPasswordHash("old-pw");
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok-unv"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-unv", "unv@gmail.com", true, "Unv User", null, null));

        when(userRepository.findByEmail("unv@gmail.com")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-unv", User.class);
            // Concurrent email verification before findAndModify runs
            mongoTemplate.updateFirst(
                    org.springframework.data.mongodb.core.query.Query.query(
                            org.springframework.data.mongodb.core.query.Criteria.where("_id").is("u-unv")
                    ),
                    new org.springframework.data.mongodb.core.query.Update()
                            .set("emailVerified", true)
                            .set("status", UserStatus.ACTIVE),
                    User.class
            );
            return java.util.Optional.ofNullable(read);
        });

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("tok-unv", null, null, null));
        assertNotNull(resp);

        User stored = mongoTemplate.findById("u-unv", User.class);
        assertEquals("sub-unv", stored.getGoogleId());
        assertEquals(UserStatus.ACTIVE, stored.getStatus());
        assertTrue(stored.isEmailVerified());
        assertEquals("old-pw", stored.getPasswordHash());
    }
}
