package com.gamagerecruiters.marketplace.modules.dispute.dto;

import java.time.Instant;
import java.util.List;

/**
 * Admin dispute chat history response backed by WP06 Messaging.
 */
public record DisputeChatHistoryResponse(
        boolean available,
        String reason,
        List<ChatMessageView> messages,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public record ChatMessageView(
            String id,
            String senderId,
            String senderName,
            String senderRole,
            String body,
            String status,
            boolean flagged,
            Instant createdAt
    ) {}
}
