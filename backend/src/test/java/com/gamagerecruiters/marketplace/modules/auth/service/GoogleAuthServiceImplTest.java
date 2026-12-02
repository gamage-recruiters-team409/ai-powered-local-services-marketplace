package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.GoogleAuthRequest;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleIdTokenVerifier.GoogleIdentity;

@ExtendWith(MockitoExtension.class)
class GoogleAuthServiceImplTest {

    private static final String CLIENT_ID = "test-client.apps.googleusercontent.com";

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuthTokenRepository authTokenRepository;

    @Mock
    private TokenService tokenService;

    @Mock
    private GoogleIdTokenVerifier googleIdTokenVerifier;

    @Mock
    private MongoTemplate mongoTemplate;

    private GoogleAuthServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new GoogleAuthServiceImpl(
                userRepository,
                authTokenRepository,
                tokenService,
                googleIdTokenVerifier,
                mongoTemplate,
                CLIENT_ID,
                15
        );
    }

    private void stubTokenIssuance() {
        when(tokenService.generateAccessToken(anyString(), anyString(), any())).thenReturn("acc-token");
        when(tokenService.generateRefreshToken()).thenReturn("ref-token");
        when(tokenService.hashToken("ref-token")).thenReturn("ref-hash");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
    }

    @Test
    @DisplayName("Blank google.client-id returns 503 GOOGLE_SIGN_IN_UNAVAILABLE")
    void blankClientIdReturns503() {
        GoogleAuthServiceImpl unconfigured = new GoogleAuthServiceImpl(
                userRepository, authTokenRepository, tokenService, googleIdTokenVerifier, mongoTemplate, "  ", 15
        );

        ApiException ex = assertThrows(
                ApiException.class,
                () -> unconfigured.authenticate(new GoogleAuthRequest("token", null, null, null))
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("GOOGLE_SIGN_IN_UNAVAILABLE", ex.getErrorCode());
    }

    @Test
    @DisplayName("Invalid Google token propagates 401 GOOGLE_TOKEN_INVALID")
    void invalidTokenReturns401() {
        when(googleIdTokenVerifier.verify("bad-token", CLIENT_ID))
                .thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID", "Invalid Google authentication token"));

        ApiException ex = assertThrows(
                ApiException.class,
                () -> service.authenticate(new GoogleAuthRequest("bad-token", null, null, null))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("Existing user matched by googleId logs in and receives tokens")
    void existingGoogleIdLogsIn() {
        GoogleIdentity identity = new GoogleIdentity("sub-1", "user@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);

        User user = new User();
        user.setId("u-1");
        user.setEmail("user@example.com");
        user.setName("Jane Doe");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setGoogleId("sub-1");
        when(userRepository.findByGoogleId("sub-1")).thenReturn(Optional.of(user));
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertEquals("acc-token", res.accessToken());
        assertEquals("u-1", res.user().id());
    }

    @Test
    @DisplayName("Existing verified local account links googleId and keeps passwordHash")
    void linkVerifiedLocalAccountKeepsPassword() {
        GoogleIdentity identity = new GoogleIdentity("sub-2", "verified@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-2")).thenReturn(Optional.empty());

        User user = new User();
        user.setId("u-2");
        user.setEmail("verified@example.com");
        user.setName("Jane Doe");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setPasswordHash("existing-bcrypt-hash");
        when(userRepository.findByEmail("verified@example.com")).thenReturn(Optional.of(user));
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(UpdateDefinition.class),
                any(FindAndModifyOptions.class),
                eq(User.class)
        )).thenAnswer(inv -> {
            user.setGoogleId("sub-2");
            return user;
        });
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertEquals("acc-token", res.accessToken());
        assertEquals("sub-2", user.getGoogleId());
        assertEquals("existing-bcrypt-hash", user.getPasswordHash());
        verify(authTokenRepository, never()).revokeAllActiveTokensByUserId(anyString());
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(User.class)
        );
        Document set = (Document) updateCaptor.getValue().getUpdateObject().get("$set");
        assertEquals(new Document("googleId", "sub-2"), set);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Email match with a different Google ID returns ACCOUNT_CONFLICT without saving")
    void emailMatchWithDifferentGoogleIdReturnsConflict() {
        GoogleIdentity identity = new GoogleIdentity("new-sub", "verified@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("new-sub")).thenReturn(Optional.empty());

        User user = new User();
        user.setId("u-2");
        user.setEmail("verified@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setGoogleId("existing-sub");
        when(userRepository.findByEmail("verified@example.com")).thenReturn(Optional.of(user));

        ResourceConflictException ex = assertThrows(
                ResourceConflictException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );

        assertEquals("ACCOUNT_CONFLICT", ex.getErrorCode());
        assertEquals("existing-sub", user.getGoogleId());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Email match with the same Google ID proceeds")
    void emailMatchWithSameGoogleIdProceeds() {
        GoogleIdentity identity = new GoogleIdentity("sub-same", "same@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-same")).thenReturn(Optional.empty());

        User user = new User();
        user.setId("u-same");
        user.setEmail("same@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setGoogleId("sub-same");
        when(userRepository.findByEmail("same@example.com")).thenReturn(Optional.of(user));
        stubTokenIssuance();

        AuthResponse response = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));

        assertEquals("acc-token", response.accessToken());
        verify(tokenService).generateAccessToken("u-same", "same@example.com", Role.CUSTOMER);
        verify(userRepository, never()).save(any());
        verify(mongoTemplate, never()).findAndModify(
                any(Query.class),
                any(UpdateDefinition.class),
                any(FindAndModifyOptions.class),
                eq(User.class)
        );
    }

    @Test
    @DisplayName("Email match with the same Google ID rejects suspended account without issuing tokens")
    void emailMatchWithSameGoogleIdRejectsSuspendedAccount() {
        GoogleIdentity identity = new GoogleIdentity("sub-suspended", "suspended@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-suspended")).thenReturn(Optional.empty());

        User user = new User();
        user.setId("u-suspended");
        user.setEmail("suspended@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.SUSPENDED);
        user.setGoogleId("sub-suspended");
        when(userRepository.findByEmail("suspended@example.com")).thenReturn(Optional.of(user));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );

        assertEquals("ACCOUNT_SUSPENDED", ex.getErrorCode());
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    @DisplayName("Existing unverified local account links googleId, verifies, clears passwordHash, and revokes tokens")
    void linkUnverifiedLocalAccountClearsPasswordAndRevokesTokens() {
        GoogleIdentity identity = new GoogleIdentity("sub-3", "unverified@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-3")).thenReturn(Optional.empty());

        User user = new User();
        user.setId("u-3");
        user.setEmail("unverified@example.com");
        user.setName("Jane Doe");
        user.setRole(Role.PROVIDER);
        user.setStatus(UserStatus.PENDING_VERIFICATION);
        user.setEmailVerified(false);
        user.setPasswordHash("attacker-password-hash");
        when(userRepository.findByEmail("unverified@example.com")).thenReturn(Optional.of(user));
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(UpdateDefinition.class),
                any(FindAndModifyOptions.class),
                eq(User.class)
        )).thenAnswer(inv -> {
            user.setGoogleId("sub-3");
            user.setEmailVerified(true);
            user.setStatus(UserStatus.ACTIVE);
            user.setPasswordHash(null);
            user.setMustChangePassword(false);
            return user;
        });
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertEquals("acc-token", res.accessToken());
        assertEquals("sub-3", user.getGoogleId());
        assertTrue(user.isEmailVerified());
        assertEquals(UserStatus.ACTIVE, user.getStatus());
        assertNull(user.getPasswordHash());
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        InOrder inOrder = inOrder(mongoTemplate, authTokenRepository, tokenService);
        inOrder.verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(User.class)
        );
        inOrder.verify(authTokenRepository).revokeAllActiveTokensByUserId("u-3");
        inOrder.verify(tokenService).generateAccessToken("u-3", "unverified@example.com", Role.PROVIDER);

        Document updateObject = updateCaptor.getValue().getUpdateObject();
        Document set = (Document) updateObject.get("$set");
        assertEquals("sub-3", set.getString("googleId"));
        assertEquals(Boolean.TRUE, set.get("emailVerified"));
        assertEquals(Boolean.FALSE, set.get("mustChangePassword"));
        assertTrue((set.containsKey("passwordHash") && set.get("passwordHash") == null)
                || updateObject.containsKey("$unset")
                && ((Document) updateObject.get("$unset")).containsKey("passwordHash"));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Admin account matched by email is rejected with 403 GOOGLE_SIGN_IN_NOT_ALLOWED")
    void adminEmailRejected403() {
        GoogleIdentity identity = new GoogleIdentity("sub-admin", "admin@example.com", true, "Admin User", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-admin")).thenReturn(Optional.empty());

        User admin = new User();
        admin.setId("a-1");
        admin.setEmail("admin@example.com");
        admin.setRole(Role.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));

        ApiException ex = assertThrows(
                ApiException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("GOOGLE_SIGN_IN_NOT_ALLOWED", ex.getErrorCode());
    }

    @Test
    @DisplayName("Suspended or deactivated account is rejected")
    void suspendedAndDeactivatedRejected() {
        GoogleIdentity identity = new GoogleIdentity("sub-susp", "susp@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);

        User suspended = new User();
        suspended.setId("u-susp");
        suspended.setRole(Role.CUSTOMER);
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findByGoogleId("sub-susp")).thenReturn(Optional.of(suspended));

        AccountStatusException ex1 = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        assertEquals("ACCOUNT_SUSPENDED", ex1.getErrorCode());

        suspended.setStatus(UserStatus.DEACTIVATED);
        AccountStatusException ex2 = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        assertEquals("ACCOUNT_DEACTIVATED", ex2.getErrorCode());
    }

    @Test
    @DisplayName("New account without role or consent returns 409 GOOGLE_SIGNUP_REQUIRED and saves nothing")
    void newAccountWithoutRoleOrConsentReturns409() {
        GoogleIdentity identity = new GoogleIdentity("sub-new", "new@example.com", true, "Jane Doe", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-new")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("new@example.com")).thenReturn(Optional.empty());

        ResourceConflictException ex = assertThrows(
                ResourceConflictException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        assertEquals("GOOGLE_SIGNUP_REQUIRED", ex.getErrorCode());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("New account with role and consent creates ACTIVE verified user with null phone and null passwordHash")
    void newAccountWithRoleAndConsentCreatesUser() {
        GoogleIdentity identity = new GoogleIdentity("sub-new2", "new2@example.com", true, "  Jane   Doe ", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-new2")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("new2@example.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId("u-new2");
            return u;
        });
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", Role.CUSTOMER, true, "1.0"));
        assertEquals("acc-token", res.accessToken());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertEquals("Jane Doe", saved.getName());
        assertEquals("new2@example.com", saved.getEmail());
        assertEquals("sub-new2", saved.getGoogleId());
        assertNull(saved.getPhone());
        assertNull(saved.getPasswordHash());
        assertTrue(saved.isEmailVerified());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertEquals(Boolean.TRUE, saved.getConsentStatus());
        assertEquals("1.0", saved.getConsentPolicyVersion());
        assertNotNull(saved.getConsentAt());
        assertEquals(Instant.class, saved.getCreatedAt().getClass());
    }

    @Test
    @DisplayName("New account with a null Google name derives its name from the email")
    void newAccountWithNullGoogleNameUsesEmailLocalPart() {
        GoogleIdentity identity = new GoogleIdentity("sub-null-name", "first.last+tag@example.com", true, null, null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-null-name")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("first.last+tag@example.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User saved = inv.getArgument(0);
            saved.setId("u-null-name");
            return saved;
        });
        stubTokenIssuance();

        service.authenticate(new GoogleAuthRequest("id-tok", Role.CUSTOMER, true, "1.0"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("first last tag", captor.getValue().getName());
    }

    @Test
    @DisplayName("New account with an invalid Google name derives its name from the email")
    void newAccountWithInvalidGoogleNameUsesEmailLocalPart() {
        GoogleIdentity identity = new GoogleIdentity("sub-invalid-name", "fallback@example.com", true, "!@#$%", null, "example.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-invalid-name")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("fallback@example.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User saved = inv.getArgument(0);
            saved.setId("u-invalid-name");
            return saved;
        });
        stubTokenIssuance();

        service.authenticate(new GoogleAuthRequest("id-tok", Role.CUSTOMER, true, "1.0"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("fallback", captor.getValue().getName());
    }

    @Test
    @DisplayName("F1: non-Gmail without hd rejects existing account with GOOGLE_EMAIL_NOT_AUTHORITATIVE before email lookup")
    void nonAuthoritativeEmailExistingAccountRejectedBeforeEmailLookup() {
        GoogleIdentity identity = new GoogleIdentity("sub-nonauth", "user@custom-domain.lk", true, "Jane Doe", null, null);
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-nonauth")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(
                ApiException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        assertEquals("GOOGLE_EMAIL_NOT_AUTHORITATIVE", ex.getErrorCode());
        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, ex.getStatus());
        verify(userRepository, never()).findByEmail(any());
        verify(userRepository, never()).save(any());
        verify(mongoTemplate, never()).findAndModify(any(), any(), any(), eq(User.class));
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    @DisplayName("F1: non-Gmail with mismatched hd rejects unknown email with GOOGLE_EMAIL_NOT_AUTHORITATIVE")
    void mismatchedHostedDomainRejectedBeforeCreation() {
        GoogleIdentity identity = new GoogleIdentity("sub-mismatch", "user@other.com", true, "Jane Doe", null, "company.com");
        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-mismatch")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(
                ApiException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", Role.CUSTOMER, true, "1.0"))
        );
        assertEquals("GOOGLE_EMAIL_NOT_AUTHORITATIVE", ex.getErrorCode());
        verify(userRepository, never()).findByEmail(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("F1: previously linked account signs in by googleId even if current token is non-authoritative")
    void previouslyLinkedAccountSignsInByGoogleIdEvenIfNonAuthoritative() {
        GoogleIdentity identity = new GoogleIdentity("sub-linked", "user@custom-domain.lk", true, "Jane Doe", null, null);
        User existing = new User();
        existing.setId("u-linked");
        existing.setEmail("user@custom-domain.lk");
        existing.setRole(Role.CUSTOMER);
        existing.setStatus(UserStatus.ACTIVE);
        existing.setGoogleId("sub-linked");

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-linked")).thenReturn(Optional.of(existing));
        stubTokenIssuance();

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertNotNull(resp);
        verify(userRepository, never()).findByEmail(any());
    }

    @Test
    @DisplayName("F2: conditional update returns null and re-read shows same subject -> idempotent success")
    void conditionalUpdateNullSameSubjectRereadSucceedsIdempotently() {
        GoogleIdentity identity = new GoogleIdentity("sub-idem", "idem@gmail.com", true, "Jane Doe", null, null);
        User unlinked = new User();
        unlinked.setId("u-idem");
        unlinked.setEmail("idem@gmail.com");
        unlinked.setRole(Role.CUSTOMER);
        unlinked.setStatus(UserStatus.ACTIVE);
        unlinked.setEmailVerified(true);

        User alreadyLinked = new User();
        alreadyLinked.setId("u-idem");
        alreadyLinked.setEmail("idem@gmail.com");
        alreadyLinked.setRole(Role.CUSTOMER);
        alreadyLinked.setStatus(UserStatus.ACTIVE);
        alreadyLinked.setEmailVerified(true);
        alreadyLinked.setGoogleId("sub-idem");

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-idem")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("idem@gmail.com")).thenReturn(Optional.of(unlinked));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(User.class))).thenReturn(null);
        when(userRepository.findById("u-idem")).thenReturn(Optional.of(alreadyLinked));
        stubTokenIssuance();

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertNotNull(resp);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("F2: conditional update returns null and re-read shows different subject -> 409 ACCOUNT_CONFLICT")
    void conditionalUpdateNullDifferentSubjectThrowsConflict() {
        GoogleIdentity identity = new GoogleIdentity("sub-new", "race@gmail.com", true, "Jane Doe", null, null);
        User unlinked = new User();
        unlinked.setId("u-race");
        unlinked.setEmail("race@gmail.com");
        unlinked.setRole(Role.CUSTOMER);
        unlinked.setStatus(UserStatus.ACTIVE);
        unlinked.setEmailVerified(true);

        User linkedToOther = new User();
        linkedToOther.setId("u-race");
        linkedToOther.setEmail("race@gmail.com");
        linkedToOther.setRole(Role.CUSTOMER);
        linkedToOther.setStatus(UserStatus.ACTIVE);
        linkedToOther.setEmailVerified(true);
        linkedToOther.setGoogleId("sub-other");

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-new")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("race@gmail.com")).thenReturn(Optional.of(unlinked));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(User.class))).thenReturn(null);
        when(userRepository.findById("u-race")).thenReturn(Optional.of(linkedToOther));

        assertThrows(
                ResourceConflictException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    @DisplayName("F1: authoritative @gmail.com identity with null hostedDomain links existing verified account via findAndModify")
    void gmailAuthoritativeIdentityLinksExistingVerifiedAccountWithNullHostedDomain() {
        GoogleIdentity identity = new GoogleIdentity("sub-gmail", "user@gmail.com", true, "Jane Doe", null, null);
        User existing = new User();
        existing.setId("u-gmail");
        existing.setEmail("user@gmail.com");
        existing.setRole(Role.CUSTOMER);
        existing.setStatus(UserStatus.ACTIVE);
        existing.setEmailVerified(true);

        User updated = new User();
        updated.setId("u-gmail");
        updated.setEmail("user@gmail.com");
        updated.setRole(Role.CUSTOMER);
        updated.setStatus(UserStatus.ACTIVE);
        updated.setEmailVerified(true);
        updated.setGoogleId("sub-gmail");

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-gmail")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("user@gmail.com")).thenReturn(Optional.of(existing));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(User.class))).thenReturn(updated);
        stubTokenIssuance();

        AuthResponse resp = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertNotNull(resp);
        verify(mongoTemplate).findAndModify(any(), any(), any(), eq(User.class));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("F2: conditional update returns null and re-read shows SUSPENDED -> throws AccountStatusException")
    void conditionalUpdateNullSuspendedOnRereadThrowsStatusError() {
        GoogleIdentity identity = new GoogleIdentity("sub-susp2", "susp2@gmail.com", true, "Jane Doe", null, null);
        User unlinked = new User();
        unlinked.setId("u-susp2");
        unlinked.setEmail("susp2@gmail.com");
        unlinked.setRole(Role.CUSTOMER);
        unlinked.setStatus(UserStatus.ACTIVE);
        unlinked.setEmailVerified(true);

        User suspended = new User();
        suspended.setId("u-susp2");
        suspended.setEmail("susp2@gmail.com");
        suspended.setRole(Role.CUSTOMER);
        suspended.setStatus(UserStatus.SUSPENDED);
        suspended.setEmailVerified(true);

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-susp2")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("susp2@gmail.com")).thenReturn(Optional.of(unlinked));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(User.class))).thenReturn(null);
        when(userRepository.findById("u-susp2")).thenReturn(Optional.of(suspended));

        assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }

    @Test
    @DisplayName("F2: second conditional update reread with the same subject and DEACTIVATED status rejects sign-in")
    void secondConditionalUpdateRereadDeactivatedWithSameSubjectThrowsStatusError() {
        GoogleIdentity identity = new GoogleIdentity("sub-deactivated", "deactivated@gmail.com", true, "Jane Doe", null, null);
        User unlinked = new User();
        unlinked.setId("u-deactivated");
        unlinked.setEmail("deactivated@gmail.com");
        unlinked.setRole(Role.CUSTOMER);
        unlinked.setStatus(UserStatus.ACTIVE);
        unlinked.setEmailVerified(true);

        User deactivatedLinked = new User();
        deactivatedLinked.setId("u-deactivated");
        deactivatedLinked.setEmail("deactivated@gmail.com");
        deactivatedLinked.setRole(Role.CUSTOMER);
        deactivatedLinked.setStatus(UserStatus.DEACTIVATED);
        deactivatedLinked.setEmailVerified(true);
        deactivatedLinked.setGoogleId("sub-deactivated");

        when(googleIdTokenVerifier.verify("id-tok", CLIENT_ID)).thenReturn(identity);
        when(userRepository.findByGoogleId("sub-deactivated")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("deactivated@gmail.com")).thenReturn(Optional.of(unlinked));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(User.class))).thenReturn(null);
        when(userRepository.findById("u-deactivated"))
                .thenReturn(Optional.of(unlinked), Optional.of(deactivatedLinked));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> service.authenticate(new GoogleAuthRequest("id-tok", null, null, null))
        );

        assertEquals("ACCOUNT_DEACTIVATED", ex.getErrorCode());
        verify(mongoTemplate, times(2)).findAndModify(
                any(Query.class),
                any(UpdateDefinition.class),
                any(FindAndModifyOptions.class),
                eq(User.class)
        );
        verify(tokenService, never()).generateAccessToken(any(), any(), any());
    }
}
