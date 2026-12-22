package com.gamagerecruiters.marketplace.modules.dispute.port;

import java.time.Instant;
import java.util.List;

/**
 * Port to read booking chat history for dispute mediation (backed by WP06 Messaging).
 */
public interface DisputeChatHistoryPort {

    Result getChatHistory(String bookingId, int page, int size);

    record ChatMessage(
            String id,
            String senderId,
            String body,
            String status,
            boolean flagged,
            Instant createdAt
    ) {}

    record Result(
            boolean available,
            String reason,
            List<ChatMessage> messages,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
        public static Result available(List<ChatMessage> messages, int page, int size, long totalElements, int totalPages) {
            return new Result(true, null, messages, page, size, totalElements, totalPages);
        }

        public static Result unavailable(String reason) {
            return new Result(false, reason, List.of(), 0, 0, 0, 0);
        }
    }
}
