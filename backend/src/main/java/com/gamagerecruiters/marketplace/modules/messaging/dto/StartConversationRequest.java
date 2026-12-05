package com.gamagerecruiters.marketplace.modules.messaging.dto;

import jakarta.validation.constraints.Size;

/**
 * Request body for starting a conversation with an initial message (text and/or attachment).
 * Exactly one target scope must be supplied: {@code bookingId}, {@code listingId}, or {@code providerId}
 * (unless {@code providerId} matches the owner of {@code listingId}).
 */
public record StartConversationRequest(
        String bookingId,
        String listingId,
        String providerId,
        @Size(max = 2000, message = "Message body cannot exceed 2000 characters") String body
) {
}
