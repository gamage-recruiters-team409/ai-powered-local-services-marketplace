package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;

public record ModerationMessageResponse(
        String id,
        String conversationId,
        String bookingId,
        String listingId,
        String senderId,
        String body,
        String text,
        MessageStatus status,
        boolean flagged,
        FlagSource flagSource,
        String hideReason,
        String hiddenBy,
        Instant hiddenAt,
        Instant createdAt,
        MessageType messageType,
        List<MessageAttachmentResponse> attachments
) {
    public ModerationMessageResponse {
        messageType = messageType == null ? MessageType.USER : messageType;
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public ModerationMessageResponse(
            String id,
            String conversationId,
            String bookingId,
            String listingId,
            String senderId,
            String body,
            String text,
            MessageStatus status,
            boolean flagged,
            FlagSource flagSource,
            String hideReason,
            String hiddenBy,
            Instant hiddenAt,
            Instant createdAt
    ) {
        this(
                id,
                conversationId,
                bookingId,
                listingId,
                senderId,
                body,
                text,
                status,
                flagged,
                flagSource,
                hideReason,
                hiddenBy,
                hiddenAt,
                createdAt,
                MessageType.USER,
                List.of()
        );
    }

    public ModerationMessageResponse(
            String id,
            String conversationId,
            String bookingId,
            String listingId,
            String senderId,
            String body,
            MessageStatus status,
            boolean flagged,
            FlagSource flagSource,
            String hideReason,
            String hiddenBy,
            Instant hiddenAt,
            Instant createdAt
    ) {
        this(id, conversationId, bookingId, listingId, senderId, body, body, status, flagged,
                flagSource, hideReason, hiddenBy, hiddenAt, createdAt, MessageType.USER, List.of());
    }
}
