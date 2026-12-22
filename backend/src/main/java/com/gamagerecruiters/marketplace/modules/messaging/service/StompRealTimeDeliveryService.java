package com.gamagerecruiters.marketplace.modules.messaging.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketSessionLifecycleService;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationResponse;

/**
 * Pushes messages and notifications to connected WebSocket clients over STOMP user queues.
 */
@Service
public class StompRealTimeDeliveryService implements RealTimeDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(StompRealTimeDeliveryService.class);

    private final SimpMessagingTemplate messagingTemplate;
    private final SimpUserRegistry simpUserRegistry;
    private final WebSocketSessionLifecycleService sessionLifecycleService;

    public StompRealTimeDeliveryService(SimpMessagingTemplate messagingTemplate, SimpUserRegistry simpUserRegistry) {
        this(messagingTemplate, simpUserRegistry, null);
    }

    @Autowired
    public StompRealTimeDeliveryService(
            SimpMessagingTemplate messagingTemplate,
            SimpUserRegistry simpUserRegistry,
            WebSocketSessionLifecycleService sessionLifecycleService
    ) {
        this.messagingTemplate = messagingTemplate;
        this.simpUserRegistry = simpUserRegistry;
        this.sessionLifecycleService = sessionLifecycleService;
    }

    @Override
    public void pushMessage(String recipientUserId, RealTimeMessagePayload payload) {
        if (recipientUserId == null || recipientUserId.isBlank() || payload == null) {
            return;
        }
        if (!hasActiveSession(recipientUserId)) {
            return;
        }
        RealTimeMessagePayload safePayload = sanitizeMessagePayload(payload);
        try {
            messagingTemplate.convertAndSendToUser(recipientUserId, MESSAGES_QUEUE, safePayload);
        } catch (Exception ex) {
            log.warn("Real-time message push failed for messageId={} errorType={}",
                    safePayload.id(), ex.getClass().getSimpleName());
        }
    }

    @Override
    public void pushNotification(String recipientUserId, NotificationResponse notification) {
        if (recipientUserId == null || recipientUserId.isBlank() || notification == null) {
            return;
        }
        if (!hasActiveSession(recipientUserId)) {
            return;
        }
        try {
            messagingTemplate.convertAndSendToUser(recipientUserId, NOTIFICATIONS_QUEUE, notification);
        } catch (Exception ex) {
            String typeName = notification.type() == null ? "UNKNOWN" : notification.type().name();
            log.warn("Real-time notification push failed for type={} errorType={}",
                    typeName, ex.getClass().getSimpleName());
        }
    }

    private boolean hasActiveSession(String userId) {
        try {
            SimpUser user = simpUserRegistry.getUser(userId);
            boolean brokerActive = user != null && user.hasSessions();
            if (sessionLifecycleService == null) {
                return brokerActive;
            }
            boolean lifecycleValid = sessionLifecycleService.ensureUserHasValidSession(userId);
            return brokerActive && lifecycleValid;
        } catch (Exception ex) {
            return false;
        }
    }

    private RealTimeMessagePayload sanitizeMessagePayload(RealTimeMessagePayload payload) {
        if (payload.status() == MessageStatus.HIDDEN
                && (payload.body() != null || (payload.attachments() != null && !payload.attachments().isEmpty()))) {
            return new RealTimeMessagePayload(
                    payload.id(),
                    payload.conversationId(),
                    payload.bookingId(),
                    payload.senderId(),
                    null,
                    MessageStatus.HIDDEN,
                    payload.createdAt(),
                    payload.listingId(),
                    payload.messageType(),
                    java.util.List.of()
            );
        }
        return payload;
    }
}
