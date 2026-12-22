package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import java.security.Principal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.auth.dto.WebSocketPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.AuthService;

/**
 * Enforces JWT authentication on STOMP {@code CONNECT}/{@code STOMP} frames and
 * restricts {@code SUBSCRIBE}/{@code SEND} frames to approved user-scoped queues.
 */
@Component
public class WebSocketAuthChannelInterceptor implements ChannelInterceptor {

    public static final String MESSAGES_DESTINATION = "/user/queue/messages";
    public static final String NOTIFICATIONS_DESTINATION = "/user/queue/notifications";

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> ALLOWED_SUBSCRIBE_DESTINATIONS = Set.of(
            MESSAGES_DESTINATION,
            NOTIFICATIONS_DESTINATION
    );

    private final AuthService authService;
    private final WebSocketSessionLifecycleService sessionLifecycleService;

    public WebSocketAuthChannelInterceptor(AuthService authService) {
        this(authService, null);
    }

    @Autowired
    public WebSocketAuthChannelInterceptor(
            AuthService authService,
            WebSocketSessionLifecycleService sessionLifecycleService
    ) {
        this.authService = authService;
        this.sessionLifecycleService = sessionLifecycleService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        if (accessor.getCommand() == null) {
            if (accessor.getMessageType() == SimpMessageType.HEARTBEAT
                    && sessionLifecycleService != null
                    && accessor.getSessionId() != null
                    && sessionLifecycleService.hasTrackedSession(accessor.getSessionId())
                    && !sessionLifecycleService.validateSession(accessor.getSessionId())) {
                return null;
            }
            return message;
        }

        StompCommand command = accessor.getCommand();
        return switch (command) {
            case CONNECT, STOMP -> authenticateConnect(message, accessor);
            case SUBSCRIBE -> authorizeSubscribe(message, accessor);
            case SEND -> throw new AccessDeniedException("Client STOMP SEND frames are not permitted");
            case DISCONNECT -> handleDisconnect(message, accessor);
            default -> message;
        };
    }

    private Message<?> authenticateConnect(Message<?> message, StompHeaderAccessor accessor) {
        String token = extractBearerToken(accessor);
        if (token == null || token.isBlank()) {
            throw new BadCredentialsException("Missing or invalid Bearer token");
        }

        WebSocketPrincipal validated = authService.validateAccessToken(token);
        if (validated == null || validated.userId() == null || validated.userId().isBlank() || validated.role() == null) {
            throw new BadCredentialsException("Failed to authenticate token");
        }

        if (sessionLifecycleService != null && accessor.getSessionId() != null) {
            sessionLifecycleService.registerConnectedSession(accessor.getSessionId(), validated, token);
        }

        StompPrincipal stompPrincipal = new StompPrincipal(validated.userId(), validated.role());
        if (accessor.isMutable()) {
            accessor.setUser(stompPrincipal);
            return message;
        }

        StompHeaderAccessor mutableAccessor = StompHeaderAccessor.wrap(message);
        mutableAccessor.setUser(stompPrincipal);
        return MessageBuilder.createMessage(message.getPayload(), mutableAccessor.getMessageHeaders());
    }

    private Message<?> authorizeSubscribe(Message<?> message, StompHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (user == null || user.getName() == null || user.getName().isBlank()) {
            throw new AccessDeniedException("Authentication is required to subscribe");
        }

        String destination = accessor.getDestination();
        if (destination == null || !ALLOWED_SUBSCRIBE_DESTINATIONS.contains(destination)) {
            throw new AccessDeniedException("Subscription destination is not permitted");
        }

        if (sessionLifecycleService != null && accessor.getSessionId() != null) {
            if (!sessionLifecycleService.validateSession(accessor.getSessionId())) {
                throw new AccessDeniedException("WebSocket session authentication is invalid or expired");
            }
        }

        return message;
    }

    private Message<?> handleDisconnect(Message<?> message, StompHeaderAccessor accessor) {
        if (sessionLifecycleService != null && accessor.getSessionId() != null) {
            sessionLifecycleService.unregisterSession(accessor.getSessionId());
        }
        return message;
    }

    private String extractBearerToken(StompHeaderAccessor accessor) {
        String headerValue = findAuthorizationHeader(accessor);
        if (headerValue == null || !headerValue.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = headerValue.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private String findAuthorizationHeader(StompHeaderAccessor accessor) {
        List<String> direct = accessor.getNativeHeader(AUTHORIZATION_HEADER);
        if (direct != null && !direct.isEmpty()) {
            return direct.get(0);
        }
        Map<String, List<String>> nativeHeaders = accessor.toNativeHeaderMap();
        for (Map.Entry<String, List<String>> entry : nativeHeaders.entrySet()) {
            if (entry.getKey() != null
                    && AUTHORIZATION_HEADER.toLowerCase(Locale.ROOT).equals(entry.getKey().toLowerCase(Locale.ROOT))
                    && entry.getValue() != null
                    && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }
}
