package com.gamagerecruiters.marketplace.modules.messaging.dto;

/**
 * Read-only lookup result indicating whether an active pre-booking conversation already exists
 * without creating one prematurely.
 */
public record ConversationLookupResponse(
        boolean exists,
        ConversationResponse conversation
) {
}
