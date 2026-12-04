package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.socket.CloseStatus;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.dto.WebSocketPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.AuthService;

class WebSocketSessionLifecycleServiceTest {

    private AuthService authService;
    private WebSocketSessionRegistry sessionRegistry;
    private WebSocketSessionLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        sessionRegistry = mock(WebSocketSessionRegistry.class);
        lifecycleService = new WebSocketSessionLifecycleService(authService, sessionRegistry);
    }

    @Test
    void validConnectedSessionRemainsEligibleForDelivery() {
        authenticatedSession("session-1", "user-1", Role.CUSTOMER, "valid-token");
        when(authService.validateAccessToken("valid-token"))
                .thenReturn(new WebSocketPrincipal("user-1", Role.CUSTOMER));

        assertThat(lifecycleService.validateSession("session-1")).isTrue();
    }

    @Test
    void expiredOrInvalidatedSessionIsClosedBeforeDelivery() {
        authenticatedSession("session-1", "user-1", Role.CUSTOMER, "expired-token");
        when(authService.validateAccessToken("expired-token"))
                .thenThrow(new BadCredentialsException("invalid"));

        assertThat(lifecycleService.validateSession("session-1")).isFalse();
        verify(sessionRegistry).invalidateSession("session-1", CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void deactivatedAccountEvictsOnlyItsInvalidSocketWhileAnotherUserCanReceive() {
        authenticatedSession("suspended-session", "suspended", Role.PROVIDER, "suspended-token");
        authenticatedSession("active-session", "active", Role.CUSTOMER, "active-token");
        when(authService.validateAccessToken("suspended-token"))
                .thenThrow(new BadCredentialsException("account inactive"));
        when(authService.validateAccessToken("active-token"))
                .thenReturn(new WebSocketPrincipal("active", Role.CUSTOMER));
        when(sessionRegistry.getSessionIdsForUser("suspended")).thenReturn(Set.of("suspended-session"));
        when(sessionRegistry.getSessionIdsForUser("active")).thenReturn(Set.of("active-session"));

        assertThat(lifecycleService.ensureUserHasValidSession("suspended")).isFalse();
        assertThat(lifecycleService.ensureUserHasValidSession("active")).isTrue();
        verify(sessionRegistry).invalidateSession("suspended-session", CloseStatus.POLICY_VIOLATION);
    }

    private void authenticatedSession(String sessionId, String userId, Role role, String token) {
        when(sessionRegistry.getAuthenticatedSession(sessionId)).thenReturn(Optional.of(
                new WebSocketSessionRegistry.AuthenticatedSession(sessionId, userId, role, token)));
    }
}
