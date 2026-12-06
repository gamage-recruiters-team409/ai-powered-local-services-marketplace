package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;

public record MessageResponse(
        String id,
        String conversationId,
        String senderId,
        String body,
        MessageStatus status,
        Instant createdAt,
        MessageType messageType,
        List<MessageAttachmentResponse> attachments
) {
    public MessageResponse {
        messageType = messageType == null ? MessageType.USER : messageType;
        attachments = status == MessageStatus.HIDDEN || attachments == null
                ? List.of()
                : List.copyOf(attachments);
    }

    public MessageResponse(
            String id,
            String conversationId,
            String senderId,
            String body,
            MessageStatus status,
            Instant createdAt
    ) {
        this(id, conversationId, senderId, body, status, createdAt, MessageType.USER, List.of());
    }
}
