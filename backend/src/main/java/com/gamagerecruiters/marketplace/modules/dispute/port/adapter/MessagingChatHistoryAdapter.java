package com.gamagerecruiters.marketplace.modules.dispute.port.adapter;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.dispute.port.DisputeChatHistoryPort;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;

/**
 * WP06 Messaging adapter for reading booking chat history during dispute mediation.
 */
@Component
public class MessagingChatHistoryAdapter implements DisputeChatHistoryPort {

    private static final Logger log = LoggerFactory.getLogger(MessagingChatHistoryAdapter.class);

    private final Optional<MessageService> messageService;

    public MessagingChatHistoryAdapter(Optional<MessageService> messageService) {
        this.messageService = messageService;
    }

    @Override
    public Result getChatHistory(String bookingId, int page, int size) {
        if (messageService.isEmpty()) {
            return Result.unavailable("Chat history will appear when messaging is connected.");
        }
        if (bookingId == null || bookingId.isBlank()) {
            return Result.available(List.of(), page, size, 0, 0);
        }
        try {
            ModerationMessagePageResponse response =
                    messageService.get().getChatHistoryForMediator(bookingId, page, size);
            List<ChatMessage> messages = response.content().stream()
                    .map(MessagingChatHistoryAdapter::toMessage)
                    .toList();
            return Result.available(
                    messages,
                    response.page(),
                    response.size(),
                    response.totalElements(),
                    response.totalPages()
            );
        } catch (RuntimeException ex) {
            log.warn("event=DISPUTE_CHAT_HISTORY_UNAVAILABLE bookingId={} cause={}",
                    bookingId, ex.getClass().getSimpleName());
            return Result.unavailable("Chat history is not available for this account or booking.");
        }
    }

    private static ChatMessage toMessage(ModerationMessageResponse msg) {
        String text = msg.body() != null ? msg.body() : msg.text();
        String status = msg.status() != null ? msg.status().name() : null;
        return new ChatMessage(
                msg.id(),
                msg.senderId(),
                text,
                status,
                msg.flagged(),
                msg.createdAt()
        );
    }
}
