package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.GoogleAuthRequest;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleIdTokenVerifier.GoogleIdentity;
import com.mongodb.client.MongoClients;

class AuthAccountStateMongoIT {

    private static MongoDBContainer mongoContainer;
    private static MongoTemplate mongoTemplate;
    private static final String TEST_DB = "gs_test_account_state";

    private UserRepository userRepository;
    private AuthTokenRepository authTokenRepository;
    private TokenService tokenService;
    private GoogleIdTokenVerifier verifier;
    private GoogleAuthServiceImpl service;

    @BeforeAll
    static void startMongo() {
        Assumptions.assumeTrue(
                DockerClientFactory.instance().isDockerAvailable(),
                "Docker is not available; skipping real-MongoDB AuthAccountStateMongoIT"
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
        when(userRepository.findById(any())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return Optional.ofNullable(mongoTemplate.findById(id, User.class));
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
    void expiredLockRead_thenSuspendedBeforeUpdate_failsWithStatusErrorAndPreservesSuspended() {
        User user = new User();
        user.setId("u-exp-susp");
        user.setEmail("expsusp@gmail.com");
        user.setName("Exp Susp");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.LOCKED);
        user.setLockStartedAt(Instant.now().minus(30, ChronoUnit.MINUTES));
        user.setFailedLoginCount(5);
        user.setGoogleId("sub-exp-susp");
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-exp-susp", "expsusp@gmail.com", true, "Exp Susp", null, null));
        when(userRepository.findByGoogleId("sub-exp-susp")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-exp-susp", User.class);
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is("u-exp-susp")),
                    new Update().set("status", UserStatus.SUSPENDED),
                    User.class
            );
            return Optional.ofNullable(read);
        });

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("tok", null, null, null))
        );
        assertEquals("ACCOUNT_SUSPENDED", ex.getErrorCode());
        assertEquals(UserStatus.SUSPENDED, mongoTemplate.findById("u-exp-susp", User.class).getStatus());
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    void expiredLockRead_thenNewerLockReplacesIt_failsAsLockedAndPreservesNewerTimestamp() {
        Instant newerLock = Instant.now().minus(2, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        User user = new User();
        user.setId("u-exp-new");
        user.setEmail("expnew@gmail.com");
        user.setName("Exp New");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.LOCKED);
        user.setLockStartedAt(Instant.now().minus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS));
        user.setFailedLoginCount(5);
        user.setGoogleId("sub-exp-new");
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-exp-new", "expnew@gmail.com", true, "Exp New", null, null));
        when(userRepository.findByGoogleId("sub-exp-new")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-exp-new", User.class);
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is("u-exp-new")),
                    new Update().set("lockStartedAt", newerLock),
                    User.class
            );
            return Optional.ofNullable(read);
        });

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("tok", null, null, null))
        );
        assertEquals("ACCOUNT_LOCKED", ex.getErrorCode());
        assertEquals(newerLock, mongoTemplate.findById("u-exp-new", User.class).getLockStartedAt());
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    void activeAccountRead_thenLockedBeforeReset_failsAsLockedAndPreservesLock() {
        Instant lockTime = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        User user = new User();
        user.setId("u-act-lock");
        user.setEmail("actlock@gmail.com");
        user.setName("Act Lock");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLoginCount(2);
        user.setGoogleId("sub-act-lock");
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-act-lock", "actlock@gmail.com", true, "Act Lock", null, null));
        when(userRepository.findByGoogleId("sub-act-lock")).thenAnswer(inv -> {
            User read = mongoTemplate.findById("u-act-lock", User.class);
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is("u-act-lock")),
                    new Update().set("status", UserStatus.LOCKED).set("lockStartedAt", lockTime),
                    User.class
            );
            return Optional.ofNullable(read);
        });

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("tok", null, null, null))
        );
        assertEquals("ACCOUNT_LOCKED", ex.getErrorCode());
        User stored = mongoTemplate.findById("u-act-lock", User.class);
        assertEquals(UserStatus.LOCKED, stored.getStatus());
        assertEquals(lockTime, stored.getLockStartedAt());
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    void activeAccountWithFailedLoginCount_noContention_succeedsAndResetsCounter() {
        User user = new User();
        user.setId("u-act-ok");
        user.setEmail("actok@gmail.com");
        user.setName("Act Ok");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLoginCount(3);
        user.setGoogleId("sub-act-ok");
        mongoTemplate.insert(user);

        when(verifier.verify(eq("tok"), eq("client-id")))
                .thenReturn(new GoogleIdentity("sub-act-ok", "actok@gmail.com", true, "Act Ok", null, null));
        when(userRepository.findByGoogleId("sub-act-ok"))
                .thenAnswer(inv -> Optional.ofNullable(mongoTemplate.findById("u-act-ok", User.class)));

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("tok", null, null, null));
        assertNotNull(resp);
        assertEquals(0, mongoTemplate.findById("u-act-ok", User.class).getFailedLoginCount());
    }
}
