package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.CloseStatus;

import com.gamagerecruiters.marketplace.modules.auth.dto.WebSocketPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.AuthService;

/**
 * Revalidates the credential and account state associated with each established
 * STOMP session.  A socket is not trusted merely because its CONNECT frame was
 * valid: delivery-time validation also catches token expiry, logout/revocation,
 * suspension and deactivation through the canonical authentication service.
 */
@Service
public class WebSocketSessionLifecycleService {

    private final AuthService authService;
    private final WebSocketSessionRegistry sessionRegistry;

    public WebSocketSessionLifecycleService(AuthService authService, WebSocketSessionRegistry sessionRegistry) {
        this.authService = authService;
        this.sessionRegistry = sessionRegistry;
    }

    public void registerConnectedSession(String sessionId, WebSocketPrincipal principal, String accessToken) {
        if (principal == null) {
            return;
        }
        sessionRegistry.registerAuthenticatedSession(sessionId, principal.userId(), principal.role(), accessToken);
    }

    public void unregisterSession(String sessionId) {
        sessionRegistry.removeSession(sessionId);
    }

    public boolean hasTrackedSession(String sessionId) {
        return sessionRegistry.hasAuthenticatedSession(sessionId);
    }

    /**
     * Validates a connected session against the current authentication/account
     * rules. Invalid sessions are immediately removed and their transport is
     * closed, preventing future protected outbound frames.
     */
    public boolean validateSession(String sessionId) {
        return sessionRegistry.getAuthenticatedSession(sessionId)
                .map(session -> {
                    try {
                        WebSocketPrincipal current = authService.validateAccessToken(session.accessToken());
                        boolean identityMatches = session.userId().equals(current.userId())
                                && session.role().equals(current.role());
                        if (!identityMatches) {
                            invalidate(sessionId);
                        }
                        return identityMatches;
                    } catch (AuthenticationException | IllegalArgumentException ex) {
                        invalidate(sessionId);
                        return false;
                    }
                })
                .orElse(false);
    }

    /**
     * Returns true only if the user still has at least one broker-tracked,
     * currently authenticated socket. Invalid sibling sessions are evicted.
     */
    public boolean ensureUserHasValidSession(String userId) {
        boolean hasValidSession = false;
        for (String sessionId : sessionRegistry.getSessionIdsForUser(userId)) {
            hasValidSession |= validateSession(sessionId);
        }
        return hasValidSession;
    }

    private void invalidate(String sessionId) {
        sessionRegistry.invalidateSession(sessionId, CloseStatus.POLICY_VIOLATION);
    }
}
