package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;

/**
 * WebSocket payload pushed to {@code /user/queue/messages}.
 * Matches REST {@link MessageResponse} masking/hidden rules and includes {@code bookingId}
 * so clients can match incoming messages to open booking conversations even before any history exists.
 */
public record RealTimeMessagePayload(
        String id,
        String conversationId,
        String bookingId,
        String senderId,
        String body,
        MessageStatus status,
        Instant createdAt
) {
    public static RealTimeMessagePayload from(MessageResponse response, String bookingId) {
        if (response == null) {
            return null;
        }
        String safeBody = response.status() == MessageStatus.HIDDEN ? null : response.body();
        return new RealTimeMessagePayload(
                response.id(),
                response.conversationId(),
                bookingId,
                response.senderId(),
                safeBody,
                response.status(),
                response.createdAt()
        );
    }
}
