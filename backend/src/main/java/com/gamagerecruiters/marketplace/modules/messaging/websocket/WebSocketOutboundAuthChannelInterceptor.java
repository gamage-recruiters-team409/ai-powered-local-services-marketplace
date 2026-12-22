package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * Guards the STOMP outbound broker channel so protected {@code MESSAGE} frames are dropped
 * and expired or invalidated sessions are closed before any payload leaves the server.
 */
@Component
public class WebSocketOutboundAuthChannelInterceptor implements ChannelInterceptor {

    private final WebSocketSessionLifecycleService sessionLifecycleService;

    public WebSocketOutboundAuthChannelInterceptor(WebSocketSessionLifecycleService sessionLifecycleService) {
        this.sessionLifecycleService = sessionLifecycleService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        if (message == null || sessionLifecycleService == null) {
            return message;
        }

        StompHeaderAccessor stompAccessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        SimpMessageHeaderAccessor simpAccessor = stompAccessor != null
                ? stompAccessor
                : MessageHeaderAccessor.getAccessor(message, SimpMessageHeaderAccessor.class);
        if (simpAccessor == null) {
            return message;
        }

        SimpMessageType messageType = simpAccessor.getMessageType();
        StompCommand command = stompAccessor != null ? stompAccessor.getCommand() : null;
        String sessionId = simpAccessor.getSessionId();

        if (messageType == SimpMessageType.MESSAGE || command == StompCommand.MESSAGE) {
            if (sessionId == null || !sessionLifecycleService.validateSession(sessionId)) {
                return null;
            }
        } else if (messageType == SimpMessageType.HEARTBEAT
                && sessionId != null
                && sessionLifecycleService.hasTrackedSession(sessionId)) {
            if (!sessionLifecycleService.validateSession(sessionId)) {
                return null;
            }
        }

        return message;
    }
}
