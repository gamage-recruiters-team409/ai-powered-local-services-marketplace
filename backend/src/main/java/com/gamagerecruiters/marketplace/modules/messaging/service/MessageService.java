package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Instant;

import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationLookupResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationPageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentDeliveryResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePollingResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationResponse;

public interface MessageService {

    ConversationPageResponse listConversations(int page, int size);

    ConversationResponse getConversation(String conversationId);

    ConversationLookupResponse lookupExistingConversation(String listingId, String providerId);

    StartConversationResponse startConversation(StartConversationRequest request);

    StartConversationResponse startConversationWithAttachment(
            String bookingId,
            String listingId,
            String providerId,
            String body,
            MultipartFile file
    );

    MessageResponse sendMessage(String bookingId, String body);

    MessageResponse sendMessageWithAttachment(String bookingId, String body, MultipartFile file);

    MessageResponse sendConversationMessage(String conversationId, String body);

    MessageResponse sendConversationMessageWithAttachment(String conversationId, String body, MultipartFile file);

    MessagePageResponse listMessages(String bookingId, int page, int size);

    MessagePollingResponse listMessagesSince(String bookingId, Instant since, String afterId);

    MessagePageResponse listConversationMessages(String conversationId, int page, int size);

    MessagePollingResponse listConversationMessagesSince(String conversationId, Instant since, String afterId);

    MessagePageResponse getChatHistory(String bookingId, int page, int size);

    ModerationMessagePageResponse getChatHistoryForMediator(String bookingId, int page, int size);

    boolean isParticipant(String conversationId, String userId);

    boolean isMessageParticipant(String messageId, String userId);

    ModerationMessageResponse getMessageForModeration(String messageId);
/**
     * Returns a short-lived signed URL for a private chat image attachment.
     * Allowed for conversation participants (unless the message is HIDDEN) and
     * authorised moderators/mediators via {@code adminAccessPolicyService.canViewArea}.
     */
    MessageAttachmentDeliveryResponse getAttachmentDeliveryUrl(String messageId, String attachmentId);

    /**
     * Participant-authorized message read for WP09 report-creation AI scoring.
     */
    ModerationMessageResponse getMessageForReport(String messageId);

    ModerationMessagePageResponse listFlaggedMessages(FlagSource flagSource, MessageStatus status,
                                                       int page, int size);

    /**
     * Count-only flagged-message total for the ADMIN dashboard (exposes no message bodies).
     */
    long countFlaggedMessages();

    /**
     * WP09 calls this from its report endpoint so the participant check cannot be forgotten.
     */
    void reportMessage(String messageId);

    /**
     * Role-free because the AI moderation path has no logged-in user.
     */
    void flagMessage(String messageId, FlagSource source);

    ModerationMessageResponse hideMessage(String messageId, String moderatorId, String reason);

    ModerationMessageResponse clearFlag(String messageId);
}
