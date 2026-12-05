package com.gamagerecruiters.marketplace.modules.messaging.dto;

/**
 * Response returned when sending the first message starts (or reuses) a conversation.
 */
public record StartConversationResponse(
        ConversationResponse conversation,
        MessageResponse message
) {
}
