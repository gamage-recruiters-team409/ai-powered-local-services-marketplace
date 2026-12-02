package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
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
        GoogleIdentity identity = new GoogleIdentity("sub-1", "user@example.com", true, "Jane Doe", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-2", "verified@example.com", true, "Jane Doe", null);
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
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertEquals("acc-token", res.accessToken());
        assertEquals("sub-2", user.getGoogleId());
        assertEquals("existing-bcrypt-hash", user.getPasswordHash());
        verify(authTokenRepository, never()).revokeAllActiveTokensByUserId(anyString());
    }

    @Test
    @DisplayName("Email match with a different Google ID returns ACCOUNT_CONFLICT without saving")
    void emailMatchWithDifferentGoogleIdReturnsConflict() {
        GoogleIdentity identity = new GoogleIdentity("new-sub", "verified@example.com", true, "Jane Doe", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-same", "same@example.com", true, "Jane Doe", null);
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
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        stubTokenIssuance();

        AuthResponse response = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));

        assertEquals("acc-token", response.accessToken());
        verify(userRepository).save(user);
    }

    @Test
    @DisplayName("Existing unverified local account links googleId, verifies, clears passwordHash, and revokes tokens")
    void linkUnverifiedLocalAccountClearsPasswordAndRevokesTokens() {
        GoogleIdentity identity = new GoogleIdentity("sub-3", "unverified@example.com", true, "Jane Doe", null);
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
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        stubTokenIssuance();

        AuthResponse res = service.authenticate(new GoogleAuthRequest("id-tok", null, null, null));
        assertEquals("acc-token", res.accessToken());
        assertEquals("sub-3", user.getGoogleId());
        assertTrue(user.isEmailVerified());
        assertEquals(UserStatus.ACTIVE, user.getStatus());
        assertNull(user.getPasswordHash());
        verify(authTokenRepository).revokeAllActiveTokensByUserId("u-3");
    }

    @Test
    @DisplayName("Admin account matched by email is rejected with 403 GOOGLE_SIGN_IN_NOT_ALLOWED")
    void adminEmailRejected403() {
        GoogleIdentity identity = new GoogleIdentity("sub-admin", "admin@example.com", true, "Admin User", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-susp", "susp@example.com", true, "Jane Doe", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-new", "new@example.com", true, "Jane Doe", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-new2", "new2@example.com", true, "  Jane   Doe ", null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-null-name", "first.last+tag@example.com", true, null, null);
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
        GoogleIdentity identity = new GoogleIdentity("sub-invalid-name", "fallback@example.com", true, "!@#$%", null);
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
}
