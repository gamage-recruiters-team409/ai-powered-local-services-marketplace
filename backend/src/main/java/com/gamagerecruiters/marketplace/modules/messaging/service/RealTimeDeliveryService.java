package com.gamagerecruiters.marketplace.modules.messaging.service;

import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationResponse;

/**
 * Best-effort real-time delivery boundary over STOMP user queues.
 * Implementations must never throw, must skip recipients without an active WebSocket session,
 * must never leak raw bodies of hidden messages, and must never log message bodies.
 */
public interface RealTimeDeliveryService {

    String MESSAGES_QUEUE = "/queue/messages";
    String NOTIFICATIONS_QUEUE = "/queue/notifications";

    void pushMessage(String recipientUserId, RealTimeMessagePayload payload);

    void pushNotification(String recipientUserId, NotificationResponse notification);

    static RealTimeDeliveryService noOp() {
        return NoOpRealTimeDeliveryService.INSTANCE;
    }

    final class NoOpRealTimeDeliveryService implements RealTimeDeliveryService {
        private static final NoOpRealTimeDeliveryService INSTANCE = new NoOpRealTimeDeliveryService();

        @Override
        public void pushMessage(String recipientUserId, RealTimeMessagePayload payload) {
            // No-op fallback when real-time delivery is not wired (e.g. isolated unit tests).
        }

        @Override
        public void pushNotification(String recipientUserId, NotificationResponse notification) {
            // No-op fallback when real-time delivery is not wired (e.g. isolated unit tests).
        }
    }
}
