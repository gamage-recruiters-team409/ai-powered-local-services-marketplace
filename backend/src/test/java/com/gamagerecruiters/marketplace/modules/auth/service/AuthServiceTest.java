package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.auth.domain.AuthToken;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.TokenType;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.CurrentUserResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.LoginRequest;
import com.gamagerecruiters.marketplace.modules.auth.dto.LogoutRequest;
import com.gamagerecruiters.marketplace.modules.auth.dto.RefreshTokenRequest;
import com.gamagerecruiters.marketplace.modules.auth.dto.RegisterRequest;
import com.gamagerecruiters.marketplace.modules.auth.dto.RegisterResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.WebSocketPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.service.EmailTokenService;

import org.springframework.http.HttpStatus;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuthTokenRepository authTokenRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private TokenService tokenService;

    @Mock
    private EmailTokenService emailTokenService;

    @Mock
    private MongoTemplate mongoTemplate;

    private AuthServiceImpl authService;

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(
                userRepository,
                authTokenRepository,
                passwordEncoder,
                tokenService,
                emailTokenService,
                mongoTemplate,
                false, // requireEmailVerification = false for dev
                5,     // maxFailedLogins = 5
                15,    // lockDurationMinutes = 15
                10     // refreshReuseGraceSeconds = 10
        );
    }

    @Test
    @DisplayName("Issue 4: Should register customer with ACTIVE status and emailVerified=false when bypass is enabled")
    void shouldRegisterCustomerWithActiveStatusAndEmailUnverified() {
        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane@example.com",
                "+94771234567",
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(any())).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn("hashedPass");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId("user-1");
            return user;
        });

        RegisterResponse response = authService.register(request);

        assertNotNull(response);
        assertEquals("user-1", response.id());
        assertEquals("jane@example.com", response.email());
        assertEquals(Role.CUSTOMER, response.role());
        assertEquals(UserStatus.ACTIVE, response.status());

        // Verify emailVerified is false
        verify(userRepository).save(org.mockito.ArgumentMatchers.argThat(u -> !u.isEmailVerified()));
    }

    @Test
    @DisplayName("Should collapse repeated inner whitespace in full name upon registration")
    void shouldNormalizeFullNameOnRegistration() {
        RegisterRequest request = new RegisterRequest(
                "  Jane    Marie   Doe  ",
                "jane.marie@example.com",
                "+94771234567",
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane.marie@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(any())).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn("hashedPass");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId("user-2");
            return user;
        });

        RegisterResponse response = authService.register(request);
        assertNotNull(response);
        verify(userRepository).save(org.mockito.ArgumentMatchers.argThat(u -> "Jane Marie Doe".equals(u.getName())));
    }

    @Test
    @DisplayName("Issue 4: Should register with PENDING_VERIFICATION and emailVerified=false when verification is required")
    void shouldRegisterWithPendingVerificationWhenRequired() {
        AuthServiceImpl serviceWithVerification = new AuthServiceImpl(
                userRepository,
                authTokenRepository,
                passwordEncoder,
                tokenService,
                emailTokenService,
                mongoTemplate,
                true, // requireEmailVerification = true
                5,
                15,
                10
        );

        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane@example.com",
                "+94771234567",
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(any())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("hashed");
        when(userRepository.save(any(User.class))).thenAnswer(i -> {
            User u = i.getArgument(0);
            u.setId("user-1");
            return u;
        });

        RegisterResponse response = serviceWithVerification.register(request);
        assertEquals(UserStatus.PENDING_VERIFICATION, response.status());
        verify(userRepository).save(org.mockito.ArgumentMatchers.argThat(u -> !u.isEmailVerified()));
    }

    @Test
    @DisplayName("Should reject self-registration with admin roles")
    void shouldRejectAdminRoleRegistration() {
        RegisterRequest request = new RegisterRequest(
                "Admin Wannabe",
                "admin@example.com",
                "+94771234567",
                "SecurePass123",
                Role.ADMIN,
                true,
                "v1.0"
        );

        ApiException ex = assertThrows(ApiException.class, () -> authService.register(request));
        assertEquals("INVALID_ROLE", ex.getErrorCode());
    }

    @Test
    @DisplayName("Should reject registration if email is duplicate")
    void shouldRejectDuplicateEmail() {
        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane@example.com",
                "+94771234567",
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane@example.com")).thenReturn(true);

        assertThrows(ResourceConflictException.class, () -> authService.register(request));
    }

    @Test
    @DisplayName("Should reject registration if phone is duplicate")
    void shouldRejectDuplicatePhone() {
        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane@example.com",
                "+94771234567",
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(any())).thenReturn(true);

        assertThrows(ResourceConflictException.class, () -> authService.register(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"+94771234567", "0771234567", "94771234567"})
    @DisplayName("Should reject registration when phone exists in any equivalent form")
    void shouldRejectEquivalentCustomerPhones(String phoneInput) {
        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane.unique@example.com",
                phoneInput,
                "SecurePass123",
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane.unique@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(argThat(phones ->
                phones != null && phones.containsAll(Set.of("+94771234567", "0771234567", "94771234567"))
        ))).thenReturn(true);

        ResourceConflictException ex = assertThrows(ResourceConflictException.class, () -> authService.register(request));
        assertEquals("PHONE_ALREADY_EXISTS", ex.getErrorCode());
        verify(userRepository).existsByPhoneIn(argThat(phones ->
                phones.contains("+94771234567") && phones.contains("0771234567") && phones.contains("94771234567")
        ));
    }

    @Test
    @DisplayName("Should reject registration password exceeding 72 UTF-8 bytes before encoding")
    void shouldRejectRegistrationPasswordOver72BytesBeforeEncoding() {
        // 73 UTF-8 bytes: "ValidPass1" (10 bytes) + 63 'a's = 73 bytes
        String longPassword = "ValidPass1" + "a".repeat(63);
        assertEquals(73, longPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);

        RegisterRequest request = new RegisterRequest(
                "Jane Doe",
                "jane.bytes@example.com",
                "+94771234567",
                longPassword,
                Role.CUSTOMER,
                true,
                "v1.0"
        );

        when(userRepository.existsByEmail("jane.bytes@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneIn(any())).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> authService.register(request));
        assertEquals("WEAK_PASSWORD", ex.getErrorCode());
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    @DisplayName("Should login successfully with active credentials")
    void shouldLoginSuccessfully() {
        LoginRequest request = new LoginRequest("user@marketplace.local", "CorrectPass1");

        User user = new User();
        user.setId("u-1");
        user.setName("John");
        user.setEmail("user@marketplace.local");
        user.setPasswordHash("hashedCorrect");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(false);

        when(userRepository.findByEmail("user@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass1", "hashedCorrect")).thenReturn(true);
        when(tokenService.generateAccessToken("u-1", "user@marketplace.local", Role.CUSTOMER)).thenReturn("jwt.token.here");
        when(tokenService.generateRefreshToken()).thenReturn("opaque-refresh-token");
        when(tokenService.hashToken("opaque-refresh-token")).thenReturn("hash-123");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        AuthResponse response = authService.login(request);

        assertNotNull(response);
        assertEquals("jwt.token.here", response.accessToken());
        assertEquals("opaque-refresh-token", response.refreshToken());
        assertEquals("Bearer", response.tokenType());
        assertEquals(900L, response.expiresIn());
        assertEquals("u-1", response.user().id());
        assertEquals("user@marketplace.local", response.user().email());
        assertFalse(response.mustChangePassword(), "mustChangePassword must be false by default");
    }

    @Test
    @DisplayName("Should include mustChangePassword=true in login response when flag is set on user")
    void shouldIncludeMustChangePasswordTrueInLoginResponse() {
        LoginRequest request = new LoginRequest("admin@marketplace.local", "CorrectPass1");
        User user = new User();
        user.setId("u-admin");
        user.setEmail("admin@marketplace.local");
        user.setPasswordHash("hashed-pw");
        user.setRole(Role.ADMIN);
        user.setStatus(UserStatus.ACTIVE);
        user.setMustChangePassword(true);

        when(userRepository.findByEmail("admin@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass1", "hashed-pw")).thenReturn(true);
        when(tokenService.generateAccessToken("u-admin", "admin@marketplace.local", Role.ADMIN)).thenReturn("jwt.token.here");
        when(tokenService.generateRefreshToken()).thenReturn("opaque-refresh-token");
        when(tokenService.hashToken("opaque-refresh-token")).thenReturn("hashed-refresh-token");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        AuthResponse response = authService.login(request);

        assertNotNull(response);
        assertTrue(response.mustChangePassword(), "Login response must expose mustChangePassword=true");
    }

    @Test
    @DisplayName("Should return generic 401 error message when user is not found")
    void shouldReturnGenericErrorOnUserNotFound() {
        LoginRequest request = new LoginRequest("unknown@marketplace.local", "SomePass123");

        when(userRepository.findByEmail("unknown@marketplace.local")).thenReturn(Optional.empty());

        BadCredentialsException ex = assertThrows(BadCredentialsException.class, () -> authService.login(request));
        assertEquals("Invalid email or password", ex.getMessage());
    }

    @Test
    @DisplayName("Should increment failed login count and lock active account after 5 failed attempts")
    void shouldLockAccountAfter5FailedLogins() {
        LoginRequest request = new LoginRequest("user@marketplace.local", "WrongPass");

        User user = new User();
        user.setId("u-1");
        user.setEmail("user@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLoginCount(4); // 4 prior failures

        when(userRepository.findByEmail("user@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass", "hashedPass")).thenReturn(false);

        assertThrows(BadCredentialsException.class, () -> authService.login(request));

        assertEquals(5, user.getFailedLoginCount());
        assertEquals(UserStatus.LOCKED, user.getStatus());
        assertNotNull(user.getLockStartedAt());
        verify(userRepository).save(user);
    }

    @Test
    @DisplayName("Issue 1: Suspended user with 5+ wrong passwords stays SUSPENDED, counter unchanged, generic 401")
    void shouldKeepSuspendedStatusOnWrongPassword() {
        LoginRequest request = new LoginRequest("suspended@marketplace.local", "WrongPass");

        User user = new User();
        user.setId("u-susp");
        user.setEmail("suspended@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setStatus(UserStatus.SUSPENDED);
        user.setFailedLoginCount(0);

        when(userRepository.findByEmail("suspended@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass", "hashedPass")).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class, () -> authService.login(request));
        assertEquals("Invalid email or password", ex.getMessage());

        assertEquals(UserStatus.SUSPENDED, user.getStatus());
        assertEquals(0, user.getFailedLoginCount());
        assertNull(user.getLockStartedAt());
        verify(userRepository, never()).save(user);
    }

    @Test
    @DisplayName("Issue 1: Deactivated user with 5+ wrong passwords stays DEACTIVATED, counter unchanged, generic 401")
    void shouldKeepDeactivatedStatusOnWrongPassword() {
        LoginRequest request = new LoginRequest("deact@marketplace.local", "WrongPass");

        User user = new User();
        user.setId("u-deact");
        user.setEmail("deact@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setStatus(UserStatus.DEACTIVATED);
        user.setFailedLoginCount(0);

        when(userRepository.findByEmail("deact@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass", "hashedPass")).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class, () -> authService.login(request));
        assertEquals("Invalid email or password", ex.getMessage());

        assertEquals(UserStatus.DEACTIVATED, user.getStatus());
        assertEquals(0, user.getFailedLoginCount());
        verify(userRepository, never()).save(user);
    }

    @Test
    @DisplayName("Issue 1: Pending verification user with wrong password stays PENDING_VERIFICATION, generic 401")
    void shouldKeepPendingVerificationStatusOnWrongPassword() {
        LoginRequest request = new LoginRequest("pending@marketplace.local", "WrongPass");

        User user = new User();
        user.setId("u-pend");
        user.setEmail("pending@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setStatus(UserStatus.PENDING_VERIFICATION);
        user.setFailedLoginCount(0);

        when(userRepository.findByEmail("pending@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass", "hashedPass")).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class, () -> authService.login(request));
        assertEquals("Invalid email or password", ex.getMessage());

        assertEquals(UserStatus.PENDING_VERIFICATION, user.getStatus());
        assertEquals(0, user.getFailedLoginCount());
        verify(userRepository, never()).save(user);
    }

    @Test
    @DisplayName("Issue 1: Suspended account is NEVER reactivated by unlock logic")
    void suspendedAccountNeverReactivatedByUnlockLogic() {
        LoginRequest request = new LoginRequest("suspended@marketplace.local", "CorrectPass");

        User user = new User();
        user.setId("u-susp");
        user.setEmail("suspended@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setStatus(UserStatus.SUSPENDED);
        user.setLockStartedAt(Instant.now().minus(30, ChronoUnit.MINUTES)); // Lock timestamp in past

        when(userRepository.findByEmail("suspended@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass", "hashedPass")).thenReturn(true);

        AccountStatusException ex = assertThrows(AccountStatusException.class, () -> authService.login(request));
        assertEquals("ACCOUNT_SUSPENDED", ex.getErrorCode());
        assertEquals(UserStatus.SUSPENDED, user.getStatus());
    }

    @Test
    @DisplayName("Should auto-unlock LOCKED account after 15 minutes duration")
    void shouldAutoUnlockAccountAfter15Minutes() {
        LoginRequest request = new LoginRequest("user@marketplace.local", "CorrectPass");

        User user = new User();
        user.setId("u-1");
        user.setName("John");
        user.setEmail("user@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.LOCKED);
        user.setFailedLoginCount(5);
        user.setLockStartedAt(Instant.now().minus(16, ChronoUnit.MINUTES)); // Locked 16 mins ago

        when(userRepository.findByEmail("user@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass", "hashedPass")).thenReturn(true);
        when(tokenService.generateAccessToken("u-1", "user@marketplace.local", Role.CUSTOMER)).thenReturn("jwt.token");
        when(tokenService.generateRefreshToken()).thenReturn("ref-tok");
        when(tokenService.hashToken("ref-tok")).thenReturn("hash");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        AuthResponse response = authService.login(request);

        assertNotNull(response);
        assertEquals(UserStatus.ACTIVE, user.getStatus());
        assertEquals(0, user.getFailedLoginCount());
    }

    @Test
    @DisplayName("Should reject login with 403 when email is not verified and password is correct")
    void shouldRejectLoginWhenPendingVerification() {
        LoginRequest request = new LoginRequest("user@marketplace.local", "CorrectPass");

        User user = new User();
        user.setEmail("user@marketplace.local");
        user.setPasswordHash("hashed");
        user.setStatus(UserStatus.PENDING_VERIFICATION);

        when(userRepository.findByEmail("user@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass", "hashed")).thenReturn(true);

        AccountStatusException ex = assertThrows(AccountStatusException.class, () -> authService.login(request));
        assertEquals("EMAIL_NOT_VERIFIED", ex.getErrorCode());
    }

    @Test
    @DisplayName("Issue 3: Concurrent refresh calls on same token - exactly 1 succeeds and N-1 fail")
    void shouldAllowOnlyOneConcurrentRefreshCall() throws InterruptedException {
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        RefreshTokenRequest request = new RefreshTokenRequest("concurrent-refresh-token");
        String tokenHash = "concurrent-token-hash";

        AuthToken validToken = new AuthToken("u-1", TokenType.REFRESH, tokenHash, Instant.now().plusSeconds(3600), Instant.now());
        User user = new User();
        user.setId("u-1");
        user.setName("Concurrent User");
        user.setEmail("concurrent@test.local");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);

        when(tokenService.hashToken("concurrent-refresh-token")).thenReturn(tokenHash);

        // Atomic simulate: only the first call succeeds via findAndConsumeValidToken
        AtomicBoolean consumed = new AtomicBoolean(false);
        when(authTokenRepository.findAndConsumeValidToken(eq(tokenHash), any(Instant.class)))
                .thenAnswer(inv -> {
                    if (consumed.compareAndSet(false, true)) {
                        return Optional.of(validToken);
                    }
                    return Optional.empty();
                });

        // For the failed attempts, findByTokenHash returns the now-used token (triggering TOKEN_REUSED)
        AuthToken usedTokenRecord = new AuthToken("u-1", TokenType.REFRESH, tokenHash, Instant.now().plusSeconds(3600), Instant.now());
        usedTokenRecord.setUsedAt(Instant.now());
        when(authTokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(usedTokenRecord));

        when(userRepository.findById("u-1")).thenReturn(Optional.of(user));
        when(tokenService.generateAccessToken("u-1", "concurrent@test.local", Role.CUSTOMER)).thenReturn("jwt.token");
        when(tokenService.generateRefreshToken()).thenReturn("new.refresh.token");
        when(tokenService.hashToken("new.refresh.token")).thenReturn("new.hash");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);
        List<Throwable> exceptions = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    authService.refresh(request);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failCount.incrementAndGet();
                    exceptions.add(e);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertEquals(1, successCount.get(), "Exactly 1 concurrent refresh request must succeed");
        assertEquals(threadCount - 1, failCount.get(), "N-1 concurrent refresh requests must fail");
        // Verify all failures were ApiException
        assertTrue(exceptions.stream().allMatch(e -> e instanceof ApiException));
    }

    @Test
    @DisplayName("Issue D: Reused refresh token within grace period returns 409 Conflict without revoking user tokens")
    void shouldReturnConflictWithoutRevokingWhenRefreshReusedWithinGracePeriod() {
        RefreshTokenRequest request = new RefreshTokenRequest("recently-used-token");

        AuthToken token = new AuthToken("u-1", TokenType.REFRESH, "hash-recent", Instant.now().plusSeconds(3600), Instant.now());
        // Used 2 seconds ago (within 10s grace period)
        token.setUsedAt(Instant.now().minusSeconds(2));

        when(tokenService.hashToken("recently-used-token")).thenReturn("hash-recent");
        when(authTokenRepository.findAndConsumeValidToken(eq("hash-recent"), any(Instant.class))).thenReturn(Optional.empty());
        when(authTokenRepository.findByTokenHash("hash-recent")).thenReturn(Optional.of(token));

        ApiException ex = assertThrows(ApiException.class, () -> authService.refresh(request));
        assertEquals("REFRESH_IN_PROGRESS", ex.getErrorCode());
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, ex.getStatus());

        // Verify tokens are NOT revoked
        verify(authTokenRepository, never()).revokeAllActiveTokensByUserId(anyString());
    }

    @Test
    @DisplayName("Issue D: Reused refresh token after grace period is rejected and revokes all active refresh tokens for the user")
    void shouldRejectReusedRefreshTokenAndRevokeUserTokens() {
        RefreshTokenRequest request = new RefreshTokenRequest("already-used-token");

        AuthToken token = new AuthToken("u-1", TokenType.REFRESH, "hash-used", Instant.now().plusSeconds(3600), Instant.now());
        // Used 30 seconds ago (outside 10s grace period)
        token.setUsedAt(Instant.now().minusSeconds(30));

        when(tokenService.hashToken("already-used-token")).thenReturn("hash-used");
        when(authTokenRepository.findAndConsumeValidToken(eq("hash-used"), any(Instant.class))).thenReturn(Optional.empty());
        when(authTokenRepository.findByTokenHash("hash-used")).thenReturn(Optional.of(token));

        ApiException ex = assertThrows(ApiException.class, () -> authService.refresh(request));
        assertEquals("TOKEN_REUSED", ex.getErrorCode());
        assertEquals(org.springframework.http.HttpStatus.UNAUTHORIZED, ex.getStatus());

        // Verify security measure: all active tokens for this user are revoked
        verify(authTokenRepository).revokeAllActiveTokensByUserId("u-1");
    }

    @Test
    @DisplayName("Issue 5: User A sending User B's refresh token on logout does not revoke User B's token")
    void shouldNotRevokeOtherUsersTokenOnLogout() {
        LogoutRequest request = new LogoutRequest("user-b-refresh-token");

        // Token belongs to User B
        AuthToken tokenB = new AuthToken("user-b", TokenType.REFRESH, "hash-b", Instant.now().plusSeconds(3600), Instant.now());

        when(tokenService.hashToken("user-b-refresh-token")).thenReturn("hash-b");
        when(authTokenRepository.findByTokenHash("hash-b")).thenReturn(Optional.of(tokenB));

        // User A attempts to logout with User B's token
        authService.logout("user-a", request);

        // Assert token B was NOT revoked and NOT saved
        assertFalse(tokenB.isRevoked());
        assertNull(tokenB.getRevokedAt());
        verify(authTokenRepository, never()).save(tokenB);
    }

    @Test
    @DisplayName("Issue 5: Owner logout revokes their own refresh token successfully")
    void shouldRevokeOwnTokenOnLogout() {
        LogoutRequest request = new LogoutRequest("owner-refresh-token");

        AuthToken ownerToken = new AuthToken("owner-1", TokenType.REFRESH, "hash-owner", Instant.now().plusSeconds(3600), Instant.now());

        when(tokenService.hashToken("owner-refresh-token")).thenReturn("hash-owner");
        when(authTokenRepository.findByTokenHash("hash-owner")).thenReturn(Optional.of(ownerToken));

        authService.logout("owner-1", request);

        assertTrue(ownerToken.isRevoked());
        assertNotNull(ownerToken.getRevokedAt());
        verify(authTokenRepository).save(ownerToken);
    }

    // =========================================================================
    // WebSocket Access Token Validation Tests
    // =========================================================================

    @Test
    @DisplayName("validateAccessToken: Should succeed and return WebSocketPrincipal with userId and current role for valid token")
    void validateAccessToken_validToken_shouldSucceed() {
        String token = "valid-token";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn(null);
        when(tokenService.getUserIdFromToken(token)).thenReturn("user-1");
        when(tokenService.getRoleFromToken(token)).thenReturn(Role.CUSTOMER);

        User user = new User();
        user.setId("user-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setMustChangePassword(false);
        when(userRepository.findById("user-1")).thenReturn(Optional.of(user));

        WebSocketPrincipal principal = authService.validateAccessToken(token);

        assertNotNull(principal);
        assertEquals("user-1", principal.userId());
        assertEquals("user-1", principal.getUserId());
        assertEquals(Role.CUSTOMER, principal.role());
        assertEquals(Role.CUSTOMER, principal.getRole());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject null and blank tokens with generic 401 error message")
    void validateAccessToken_nullOrBlank_shouldThrow() {
        BadCredentialsException exNull = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(null));
        assertEquals("Failed to authenticate token", exNull.getMessage());

        BadCredentialsException exBlank = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken("   "));
        assertEquals("Failed to authenticate token", exBlank.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject expired token with generic 401 error message")
    void validateAccessToken_expiredToken_shouldThrow() {
        String token = "expired-token";
        when(tokenService.validateToken(token)).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject badly signed token with generic 401 error message")
    void validateAccessToken_badSignature_shouldThrow() {
        String token = "bad-sig-token";
        when(tokenService.validateToken(token)).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject malformed token with generic 401 error message")
    void validateAccessToken_malformedToken_shouldThrow() {
        String token = "malformed.jwt.token";
        when(tokenService.validateToken(token)).thenReturn(false);

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject token carrying REFRESH type claim with generic 401 error message")
    void validateAccessToken_refreshTypeToken_shouldThrow() {
        String token = "refresh-token-in-jwt";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn("REFRESH");

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject unknown user not found in database with generic 401 error message")
    void validateAccessToken_unknownUser_shouldThrow() {
        String token = "valid-token-unknown-user";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn(null);
        when(tokenService.getUserIdFromToken(token)).thenReturn("unknown-user");
        when(tokenService.getRoleFromToken(token)).thenReturn(Role.CUSTOMER);

        when(userRepository.findById("unknown-user")).thenReturn(Optional.empty());

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject user with non-ACTIVE status (PENDING_VERIFICATION, LOCKED, SUSPENDED, DEACTIVATED)")
    void validateAccessToken_nonActiveStatuses_shouldThrow() {
        for (UserStatus nonActiveStatus : List.of(
                UserStatus.PENDING_VERIFICATION,
                UserStatus.LOCKED,
                UserStatus.SUSPENDED,
                UserStatus.DEACTIVATED)) {

            String token = "token-" + nonActiveStatus;
            when(tokenService.validateToken(token)).thenReturn(true);
            when(tokenService.getTokenType(token)).thenReturn(null);
            when(tokenService.getUserIdFromToken(token)).thenReturn("u-" + nonActiveStatus);
            when(tokenService.getRoleFromToken(token)).thenReturn(Role.CUSTOMER);

            User user = new User();
            user.setId("u-" + nonActiveStatus);
            user.setRole(Role.CUSTOMER);
            user.setStatus(nonActiveStatus);
            when(userRepository.findById("u-" + nonActiveStatus)).thenReturn(Optional.of(user));

            BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                    () -> authService.validateAccessToken(token),
                    "Expected rejection for status: " + nonActiveStatus);
            assertEquals("Failed to authenticate token", ex.getMessage());
        }
    }

    @Test
    @DisplayName("validateAccessToken: Should reject user with mustChangePassword = true with generic 401 error message")
    void validateAccessToken_mustChangePassword_shouldThrow() {
        String token = "must-change-pass-token";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn(null);
        when(tokenService.getUserIdFromToken(token)).thenReturn("user-must-change");
        when(tokenService.getRoleFromToken(token)).thenReturn(Role.CUSTOMER);

        User user = new User();
        user.setId("user-must-change");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setMustChangePassword(true);
        when(userRepository.findById("user-must-change")).thenReturn(Optional.of(user));

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should reject token when role was changed in database after token was issued")
    void validateAccessToken_roleChangedInDatabase_shouldThrow() {
        String token = "stale-admin-token";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn(null);
        when(tokenService.getUserIdFromToken(token)).thenReturn("user-demoted");
        when(tokenService.getRoleFromToken(token)).thenReturn(Role.ADMIN);

        User user = new User();
        user.setId("user-demoted");
        user.setRole(Role.CUSTOMER); // demoted in database
        user.setStatus(UserStatus.ACTIVE);
        user.setMustChangePassword(false);
        when(userRepository.findById("user-demoted")).thenReturn(Optional.of(user));

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                () -> authService.validateAccessToken(token));
        assertEquals("Failed to authenticate token", ex.getMessage());
    }

    @Test
    @DisplayName("validateAccessToken: Should succeed when emailVerified is false but status is ACTIVE (dev bypass rule)")
    void validateAccessToken_activeStatusWithUnverifiedEmail_shouldSucceed() {
        String token = "bypass-token";
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getTokenType(token)).thenReturn(null);
        when(tokenService.getUserIdFromToken(token)).thenReturn("user-bypass");
        when(tokenService.getRoleFromToken(token)).thenReturn(Role.PROVIDER);

        User user = new User();
        user.setId("user-bypass");
        user.setRole(Role.PROVIDER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(false); // unverified email with active status via bypass
        user.setMustChangePassword(false);
        when(userRepository.findById("user-bypass")).thenReturn(Optional.of(user));

        WebSocketPrincipal principal = authService.validateAccessToken(token);

        assertNotNull(principal);
        assertEquals("user-bypass", principal.userId());
        assertEquals(Role.PROVIDER, principal.role());
    }

    @Test
    @DisplayName("lastActiveAt: Successful login sets lastActiveAt timestamp on user")
    void shouldSetLastActiveAtOnSuccessfulLogin() {
        LoginRequest request = new LoginRequest("active-user@marketplace.local", "Password123!");

        User user = new User();
        user.setId("u-active-1");
        user.setName("Active User");
        user.setEmail("active-user@marketplace.local");
        user.setPasswordHash("hashedPass");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        assertNull(user.getLastActiveAt(), "lastActiveAt must initially be null");

        when(userRepository.findByEmail("active-user@marketplace.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password123!", "hashedPass")).thenReturn(true);
        when(tokenService.generateAccessToken("u-active-1", "active-user@marketplace.local", Role.CUSTOMER)).thenReturn("jwt");
        when(tokenService.generateRefreshToken()).thenReturn("refresh-token");
        when(tokenService.hashToken("refresh-token")).thenReturn("hash");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        Instant beforeLogin = Instant.now().minusSeconds(1);
        authService.login(request);
        Instant afterLogin = Instant.now().plusSeconds(1);

        assertNotNull(user.getLastActiveAt(), "lastActiveAt must be set on successful login");
        assertTrue(user.getLastActiveAt().isAfter(beforeLogin) && user.getLastActiveAt().isBefore(afterLogin),
                "lastActiveAt must be set to current timestamp");
        verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        verify(userRepository, never()).save(user);
    }

    @Test
    @DisplayName("lastActiveAt: Successful token refresh sets lastActiveAt timestamp on user")
    void shouldSetLastActiveAtOnSuccessfulRefresh() {
        RefreshTokenRequest request = new RefreshTokenRequest("valid-refresh-token");
        String tokenHash = "token-hash-123";

        AuthToken validToken = new AuthToken("u-refresh-1", TokenType.REFRESH, tokenHash,
                Instant.now().plusSeconds(3600), Instant.now());

        User user = new User();
        user.setId("u-refresh-1");
        user.setName("Refresh User");
        user.setEmail("refresh-user@marketplace.local");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        assertNull(user.getLastActiveAt(), "lastActiveAt must initially be null");

        when(tokenService.hashToken("valid-refresh-token")).thenReturn(tokenHash);
        when(authTokenRepository.findAndConsumeValidToken(eq(tokenHash), any(Instant.class)))
                .thenReturn(Optional.of(validToken));
        when(userRepository.findById("u-refresh-1")).thenReturn(Optional.of(user));
        when(tokenService.generateAccessToken("u-refresh-1", "refresh-user@marketplace.local", Role.CUSTOMER)).thenReturn("jwt");
        when(tokenService.generateRefreshToken()).thenReturn("new-refresh-token");
        when(tokenService.hashToken("new-refresh-token")).thenReturn("new-hash");
        when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

        Instant beforeRefresh = Instant.now().minusSeconds(1);
        authService.refresh(request);
        Instant afterRefresh = Instant.now().plusSeconds(1);

        assertNotNull(user.getLastActiveAt(), "lastActiveAt must be set on successful refresh");
        assertTrue(user.getLastActiveAt().isAfter(beforeRefresh) && user.getLastActiveAt().isBefore(afterRefresh),
                "lastActiveAt must be set to current timestamp");
        verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        verify(userRepository, never()).save(user);
    }

    @Test
    @DisplayName("F3: Token refresh rejects inactive user with 401 ACCOUNT_NOT_ACTIVE")
    void shouldRejectRefreshWhenUserIsNotActive() {
        RefreshTokenRequest request = new RefreshTokenRequest("valid-refresh-token");
        String tokenHash = "token-hash-inactive";

        AuthToken validToken = new AuthToken("u-inactive", TokenType.REFRESH, tokenHash,
                Instant.now().plusSeconds(3600), Instant.now());

        User user = new User();
        user.setId("u-inactive");
        user.setName("Inactive User");
        user.setEmail("inactive-user@marketplace.local");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.SUSPENDED);

        when(tokenService.hashToken("valid-refresh-token")).thenReturn(tokenHash);
        when(authTokenRepository.findAndConsumeValidToken(eq(tokenHash), any(Instant.class)))
                .thenReturn(Optional.of(validToken));
        when(userRepository.findById("u-inactive")).thenReturn(Optional.of(user));

        ApiException ex = assertThrows(ApiException.class, () -> authService.refresh(request));

        assertEquals("ACCOUNT_NOT_ACTIVE", ex.getErrorCode());
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    @DisplayName("EXTRA 2: Login succeeds even when lastActiveAt targeted write fails and logs safely without secrets")
    void shouldSucceedLoginEvenWhenLastActiveAtUpdateThrows() {
        ch.qos.logback.classic.Logger serviceLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(AuthServiceImpl.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> listAppender = new ch.qos.logback.core.read.ListAppender<>();
        listAppender.start();
        serviceLogger.addAppender(listAppender);

        try {
            LoginRequest request = new LoginRequest("active-user@marketplace.local", "Password123!");

            User user = new User();
            user.setId("u-active-2");
            user.setName("Active User 2");
            user.setEmail("active-user2@marketplace.local");
            user.setPasswordHash("hashedPass");
            user.setRole(Role.CUSTOMER);
            user.setStatus(UserStatus.ACTIVE);

            when(userRepository.findByEmail("active-user@marketplace.local")).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("Password123!", "hashedPass")).thenReturn(true);
            when(tokenService.generateAccessToken("u-active-2", "active-user2@marketplace.local", Role.CUSTOMER)).thenReturn("jwt");
            when(tokenService.generateRefreshToken()).thenReturn("refresh-token");
            when(tokenService.hashToken("refresh-token")).thenReturn("hash");
            when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
            when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

            String fakeSecret = "mongodb://user:super_secret_credentials@host:27017";
            when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                    .thenThrow(new RuntimeException(fakeSecret));

            AuthResponse response = assertDoesNotThrow(() -> authService.login(request));

            assertNotNull(response);
            assertEquals("jwt", response.accessToken());
            assertEquals("refresh-token", response.refreshToken());

            boolean foundWarning = false;
            for (ch.qos.logback.classic.spi.ILoggingEvent event : listAppender.list) {
                String formatted = event.getFormattedMessage();
                assertFalse(formatted.contains(fakeSecret), "Log message must not contain secret");
                assertFalse(formatted.contains("super_secret_credentials"), "Log message must not contain raw credentials");
                assertNull(event.getThrowableProxy(), "Throwable proxy must not be attached to log event");
                if (formatted.contains("Failed to record lastActiveAt for user u-active-2: RuntimeException")) {
                    foundWarning = true;
                }
            }
            assertTrue(foundWarning, "Expected warning log with userId and RuntimeException simple name");
        } finally {
            serviceLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("EXTRA 2: Refresh succeeds even when lastActiveAt targeted write fails and logs safely without secrets")
    void shouldSucceedRefreshEvenWhenLastActiveAtUpdateThrows() {
        ch.qos.logback.classic.Logger serviceLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(AuthServiceImpl.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> listAppender = new ch.qos.logback.core.read.ListAppender<>();
        listAppender.start();
        serviceLogger.addAppender(listAppender);

        try {
            RefreshTokenRequest request = new RefreshTokenRequest("valid-refresh-token");
            String tokenHash = "token-hash-error";

            AuthToken validToken = new AuthToken("u-refresh-2", TokenType.REFRESH, tokenHash,
                    Instant.now().plusSeconds(3600), Instant.now());

            User user = new User();
            user.setId("u-refresh-2");
            user.setName("Refresh User 2");
            user.setEmail("refresh-user2@marketplace.local");
            user.setRole(Role.CUSTOMER);
            user.setStatus(UserStatus.ACTIVE);

            when(tokenService.hashToken("valid-refresh-token")).thenReturn(tokenHash);
            when(authTokenRepository.findAndConsumeValidToken(eq(tokenHash), any(Instant.class)))
                    .thenReturn(Optional.of(validToken));
            when(userRepository.findById("u-refresh-2")).thenReturn(Optional.of(user));
            when(tokenService.generateAccessToken("u-refresh-2", "refresh-user2@marketplace.local", Role.CUSTOMER)).thenReturn("jwt");
            when(tokenService.generateRefreshToken()).thenReturn("new-refresh-token");
            when(tokenService.hashToken("new-refresh-token")).thenReturn("new-hash");
            when(tokenService.getAccessTokenExpirationSeconds()).thenReturn(900L);
            when(tokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);

            String fakeSecret = "mongodb://user:super_secret_credentials@host:27017";
            when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                    .thenThrow(new RuntimeException(fakeSecret));

            AuthResponse response = assertDoesNotThrow(() -> authService.refresh(request));

            assertNotNull(response);
            assertEquals("jwt", response.accessToken());
            assertEquals("new-refresh-token", response.refreshToken());

            boolean foundWarning = false;
            for (ch.qos.logback.classic.spi.ILoggingEvent event : listAppender.list) {
                String formatted = event.getFormattedMessage();
                assertFalse(formatted.contains(fakeSecret), "Log message must not contain secret");
                assertFalse(formatted.contains("super_secret_credentials"), "Log message must not contain raw credentials");
                assertNull(event.getThrowableProxy(), "Throwable proxy must not be attached to log event");
                if (formatted.contains("Failed to record lastActiveAt for user u-refresh-2: RuntimeException")) {
                    foundWarning = true;
                }
            }
            assertTrue(foundWarning, "Expected warning log with userId and RuntimeException simple name");
        } finally {
            serviceLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("getCurrentUser: returns user profile with profileImageUrl when image is set")
    void getCurrentUser_withProfileImageUrl_returnsUserWithImage() {
        User user = new User();
        user.setId("u-100");
        user.setName("Alice");
        user.setEmail("alice@example.com");
        user.setPhone("+94771112233");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        user.setProfileImageUrl("https://res.cloudinary.com/demo/image/upload/alice.jpg");

        when(userRepository.findById("u-100")).thenReturn(Optional.of(user));

        CurrentUserResponse response = authService.getCurrentUser("u-100");

        assertNotNull(response);
        assertEquals("u-100", response.id());
        assertEquals("Alice", response.name());
        assertEquals("alice@example.com", response.email());
        assertEquals("+94771112233", response.phone());
        assertEquals(Role.CUSTOMER, response.role());
        assertEquals(UserStatus.ACTIVE, response.status());
        assertTrue(response.emailVerified());
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), response.createdAt());
        assertEquals("https://res.cloudinary.com/demo/image/upload/alice.jpg", response.profileImageUrl());
    }

    @Test
    @DisplayName("getCurrentUser: returns user profile with null profileImageUrl when image is not set")
    void getCurrentUser_withoutProfileImageUrl_returnsUserWithNullImage() {
        User user = new User();
        user.setId("u-101");
        user.setName("Bob");
        user.setEmail("bob@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(false);
        user.setCreatedAt(Instant.parse("2026-01-02T00:00:00Z"));
        user.setProfileImageUrl(null);

        when(userRepository.findById("u-101")).thenReturn(Optional.of(user));

        CurrentUserResponse response = authService.getCurrentUser("u-101");

        assertNotNull(response);
        assertEquals("u-101", response.id());
        assertEquals("Bob", response.name());
        assertNull(response.profileImageUrl());
    }

    @Test
    @DisplayName("Password login on Google-only account (passwordHash null) fails with generic BadCredentialsException and no NPE")
    void passwordLoginOnGoogleOnlyAccountFailsGenerically() {
        User googleUser = new User();
        googleUser.setId("u-google");
        googleUser.setEmail("google@example.com");
        googleUser.setRole(Role.CUSTOMER);
        googleUser.setStatus(UserStatus.ACTIVE);
        googleUser.setPasswordHash(null);

        when(userRepository.findByEmail("google@example.com")).thenReturn(Optional.of(googleUser));

        BadCredentialsException ex = assertThrows(
                BadCredentialsException.class,
                () -> authService.login(new LoginRequest("google@example.com", "AnyPass123!"))
        );
        assertEquals("Invalid email or password", ex.getMessage());
        verify(passwordEncoder).matches(eq("AnyPass123!"), anyString());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("F3: 10 consecutive wrong-password attempts on passwordHash==null account never lock or increment failedLoginCount")
    void tenWrongPasswordAttemptsOnGoogleOnlyAccountNeverLock() {
        User googleUser = new User();
        googleUser.setId("u-google-10");
        googleUser.setEmail("google10@gmail.com");
        googleUser.setRole(Role.CUSTOMER);
        googleUser.setStatus(UserStatus.ACTIVE);
        googleUser.setPasswordHash(null);
        googleUser.setFailedLoginCount(0);

        when(userRepository.findByEmail("google10@gmail.com")).thenReturn(Optional.of(googleUser));

        for (int i = 0; i < 10; i++) {
            final int attempt = i;
            BadCredentialsException ex = assertThrows(
                    BadCredentialsException.class,
                    () -> authService.login(new LoginRequest("google10@gmail.com", "WrongPass" + attempt))
            );
            assertEquals("Invalid email or password", ex.getMessage());
        }

        assertEquals(0, googleUser.getFailedLoginCount());
        assertEquals(UserStatus.ACTIVE, googleUser.getStatus());
        assertNull(googleUser.getLockStartedAt());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("WP01-DEF-005: login throws 503 SERVICE_UNAVAILABLE when userRepository.findByEmail throws DataAccessException")
    void login_dataAccessException_throws503ServiceUnavailable() {
        when(userRepository.findByEmail("user@example.com"))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("MongoDB unreachable"));

        com.gamagerecruiters.marketplace.common.exception.ApiException ex = assertThrows(
                com.gamagerecruiters.marketplace.common.exception.ApiException.class,
                () -> authService.login(new LoginRequest("user@example.com", "AnyPass123!"))
        );
        assertEquals(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("SERVICE_UNAVAILABLE", ex.getErrorCode());
    }
}
