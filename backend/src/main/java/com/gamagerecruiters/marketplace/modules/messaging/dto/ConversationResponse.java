package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;

public record ConversationResponse(
        String id,
        String bookingId,
        String customerId,
        String providerId,
        Instant lastMessageAt,
        Instant updatedAt,
        String listingId,
        String seriesId,
        String otherParticipantId,
        String otherParticipantName,
        String lastMessagePreview,
        boolean lastMessageHasAttachment,
        String contextLabel,
        boolean contactVisible,
        Instant expiresAt
) {
    public ConversationResponse(
            String id,
            String bookingId,
            String customerId,
            String providerId,
            Instant lastMessageAt,
            Instant updatedAt
    ) {
        this(
                id,
                bookingId,
                customerId,
                providerId,
                lastMessageAt,
                updatedAt,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                false,
                null
        );
    }
}
