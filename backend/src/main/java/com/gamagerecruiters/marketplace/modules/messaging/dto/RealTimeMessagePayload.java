package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;

/**
 * WebSocket payload pushed to {@code /user/queue/messages}.
 * Matches REST {@link MessageResponse} masking/hidden rules and includes {@code bookingId}
 * and {@code listingId} so clients can match incoming messages to open conversations even
 * before any history exists.
 */
public record RealTimeMessagePayload(
        String id,
        String conversationId,
        String bookingId,
        String senderId,
        String body,
        MessageStatus status,
        Instant createdAt,
        String listingId,
        MessageType messageType,
        List<MessageAttachmentResponse> attachments
) {
    public RealTimeMessagePayload {
        messageType = messageType == null ? MessageType.USER : messageType;
        attachments = status == MessageStatus.HIDDEN || attachments == null
                ? List.of()
                : List.copyOf(attachments);
    }

    public RealTimeMessagePayload(
            String id,
            String conversationId,
            String bookingId,
            String senderId,
            String body,
            MessageStatus status,
            Instant createdAt
    ) {
        this(id, conversationId, bookingId, senderId, body, status, createdAt, null, MessageType.USER, List.of());
    }

    public static RealTimeMessagePayload from(MessageResponse response, String bookingId) {
        return from(response, bookingId, null);
    }

    public static RealTimeMessagePayload from(MessageResponse response, String bookingId, String listingId) {
        if (response == null) {
            return null;
        }
        boolean hidden = response.status() == MessageStatus.HIDDEN;
        String safeBody = hidden ? null : response.body();
        List<MessageAttachmentResponse> safeAttachments = hidden ? List.of() : response.attachments();
        return new RealTimeMessagePayload(
                response.id(),
                response.conversationId(),
                bookingId,
                response.senderId(),
                safeBody,
                response.status(),
                response.createdAt(),
                listingId,
                response.messageType(),
                safeAttachments
        );
    }
}
