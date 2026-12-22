package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

/**
 * Tracks active WebSocket transport sessions and their STOMP-authenticated tokens
 * so expired or invalidated sessions can be evicted before protected payloads are sent.
 * Never logs raw tokens or payload bodies.
 */
@Component
public class WebSocketSessionRegistry {

    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionRegistry.class);

    public record AuthenticatedSession(String sessionId, String userId, Role role, String accessToken) {
        public AuthenticatedSession {
            if (sessionId == null || sessionId.isBlank()) {
                throw new IllegalArgumentException("sessionId must not be blank");
            }
            if (userId == null || userId.isBlank()) {
                throw new IllegalArgumentException("userId must not be blank");
            }
            Objects.requireNonNull(role, "role must not be null");
            if (accessToken == null || accessToken.isBlank()) {
                throw new IllegalArgumentException("accessToken must not be blank");
            }
        }
    }

    private final ConcurrentHashMap<String, WebSocketSession> transportSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AuthenticatedSession> authenticatedSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> userSessionIds = new ConcurrentHashMap<>();

    public void registerTransportSession(WebSocketSession session) {
        if (session == null || session.getId() == null || session.getId().isBlank()) {
            return;
        }
        transportSessions.put(session.getId(), session);
    }

    public void registerAuthenticatedSession(String sessionId, String userId, Role role, String accessToken) {
        if (sessionId == null || sessionId.isBlank() || userId == null || userId.isBlank()
                || role == null || accessToken == null || accessToken.isBlank()) {
            return;
        }
        AuthenticatedSession previous = authenticatedSessions.put(
                sessionId,
                new AuthenticatedSession(sessionId, userId, role, accessToken)
        );
        if (previous != null && !previous.userId().equals(userId)) {
            detachUserSession(previous.userId(), sessionId);
        }
        userSessionIds.computeIfAbsent(userId, ignored -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    public Optional<AuthenticatedSession> getAuthenticatedSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(authenticatedSessions.get(sessionId));
    }

    public boolean hasAuthenticatedSession(String sessionId) {
        return sessionId != null && authenticatedSessions.containsKey(sessionId);
    }

    public Set<String> getSessionIdsForUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return Set.of();
        }
        Set<String> sessions = userSessionIds.get(userId);
        return sessions == null || sessions.isEmpty() ? Set.of() : Set.copyOf(sessions);
    }

    public void removeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        AuthenticatedSession removed = authenticatedSessions.remove(sessionId);
        if (removed != null) {
            detachUserSession(removed.userId(), sessionId);
        }
        transportSessions.remove(sessionId);
    }

    public void invalidateSession(String sessionId, CloseStatus closeStatus) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        AuthenticatedSession removed = authenticatedSessions.remove(sessionId);
        if (removed != null) {
            detachUserSession(removed.userId(), sessionId);
        }
        WebSocketSession socket = transportSessions.remove(sessionId);
        if (socket != null && socket.isOpen()) {
            CloseStatus targetStatus = closeStatus != null ? closeStatus : CloseStatus.POLICY_VIOLATION;
            try {
                socket.close(targetStatus);
            } catch (Exception ex) {
                log.debug("Failed to close invalidated WebSocket sessionId={} errorType={}",
                        sessionId, ex.getClass().getSimpleName());
            }
        }
    }

    private void detachUserSession(String userId, String sessionId) {
        userSessionIds.computeIfPresent(userId, (ignored, set) -> {
            set.remove(sessionId);
            return set.isEmpty() ? null : set;
        });
    }
}
