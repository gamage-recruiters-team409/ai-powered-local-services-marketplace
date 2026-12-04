package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupRecord;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.repository.AttachmentCleanupRecordRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AttachmentCleanupRetryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final String PUBLIC_ID = "pub-never-lost";

    @Mock private ConversationRepository conversationRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private BookingFacade bookingFacade;
    @Mock private MessagingStoragePort storagePort;
    @Mock private AttachmentCleanupRecordRepository attachmentCleanupRecordRepository;
    @Mock private MongoTemplate mongoTemplate;

    private ConversationRetentionService retentionService;

    @BeforeEach
    void setUp() {
        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, null, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));
        when(conversationRepository.save(any(Conversation.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(attachmentCleanupRecordRepository.save(any(AttachmentCleanupRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void storageDeleteFailsMessageDocumentsRemovedCleanupRecordRemainsWithPublicId() {
        Conversation conv = new Conversation();
        conv.setId("conv-f4");
        conv.setExpiresAt(NOW.minusSeconds(60));

        Message msg = new Message();
        msg.setId("msg-f4");
        msg.setConversationId("conv-f4");
        msg.setAttachments(List.of(new MessageAttachment(
                "att-1", "/api/v1/messages/msg-f4/attachments/att-1",
                PUBLIC_ID, "photo.jpg", "image/jpeg", 1024)));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(conversationRepository.findById("conv-f4")).thenReturn(Optional.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-f4")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-f4", MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId("conv-f4")).thenReturn(List.of(msg));
        doThrow(new RuntimeException("Cloudinary timeout")).when(storagePort).delete(PUBLIC_ID);

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(messageRepository).deleteByConversationId("conv-f4");
        verify(conversationRepository).delete(conv);
        verify(attachmentCleanupRecordRepository).save(any(AttachmentCleanupRecord.class));
    }

    @Test
    void retrySucceedsAndRecordCompletedPublicIdNeverLost() {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId("rec-f4");
        record.setPublicId(PUBLIC_ID);
        record.setConversationId("conv-f4");
        record.setAttempts(1);
        record.setStatus(AttachmentCleanupStatus.PENDING);

        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(record));

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isEqualTo(1);
        assertThat(record.getStatus()).isEqualTo(AttachmentCleanupStatus.COMPLETED);
        assertThat(record.getPublicId()).isEqualTo(PUBLIC_ID);
        verify(storagePort).delete(PUBLIC_ID);
    }

    @Test
    void retryAfterMultipleFailuresPreservesPublicId() {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId("rec-f4-multi");
        record.setPublicId(PUBLIC_ID);
        record.setConversationId("conv-f4");
        record.setAttempts(3);
        record.setStatus(AttachmentCleanupStatus.PENDING);

        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(record));
        doThrow(new RuntimeException("still failing")).when(storagePort).delete(PUBLIC_ID);

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isZero();
        assertThat(record.getAttempts()).isEqualTo(4);
        assertThat(record.getPublicId()).isEqualTo(PUBLIC_ID);
        assertThat(record.getStatus()).isEqualTo(AttachmentCleanupStatus.PENDING);
    }

    @Test
    void maxAttemptsReachedMarksRecordFailed() {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId("rec-f4-max");
        record.setPublicId(PUBLIC_ID);
        record.setConversationId("conv-f4");
        record.setAttempts(10);
        record.setStatus(AttachmentCleanupStatus.PENDING);

        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(record));

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isZero();
        assertThat(record.getStatus()).isEqualTo(AttachmentCleanupStatus.FAILED);
        assertThat(record.getPublicId()).isEqualTo(PUBLIC_ID);
    }

    @Test
    void retryQueriesOnlyPendingRecords() {
        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of());

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isZero();
        verify(attachmentCleanupRecordRepository)
                .findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING);
        verify(storagePort, org.mockito.Mockito.never()).delete(any());
    }

    @Test
    void failedDeferredCleanupRetainsRecordForRetry() {
        Conversation conv = expiredConversation("conv-f4-lookup-fail");
        Message msg = messageWithAttachment("msg-f4-lookup-fail", conv.getId());
        AttachmentCleanupRecord existing = cleanupRecord("rec-lookup-fail", 0);
        existing.setConversationId(conv.getId());

        stubExpiredConversation(conv, msg);

        retentionService.cleanupExpiredConversations(50);

        verify(attachmentCleanupRecordRepository).save(
                org.mockito.ArgumentMatchers.argThat(record ->
                        PUBLIC_ID.equals(record.getPublicId())
                                && conv.getId().equals(record.getConversationId())));
        org.mockito.Mockito.verifyNoInteractions(storagePort);

        when(attachmentCleanupRecordRepository
                .findTop100ByStatusOrderByLastAttemptAtAsc(
                        com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(existing));

        when(conversationRepository.existsById(conv.getId())).thenReturn(false);
        doThrow(new RuntimeException("Cloudinary timeout"))
                .when(storagePort).delete(PUBLIC_ID);

        assertThat(retentionService.retryPendingAttachmentCleanups()).isZero();
        assertThat(existing.getAttempts()).isEqualTo(1);
        assertThat(existing.getPublicId()).isEqualTo(PUBLIC_ID);
        assertThat(existing.getStatus().name()).isEqualTo("PENDING");

        verify(attachmentCleanupRecordRepository).save(existing);
    }

    @Test
    void successfulDeferredCleanupCompletesRecord() {
        Conversation conv = expiredConversation("conv-f4-lookup-ok");
        Message msg = messageWithAttachment("msg-f4-lookup-ok", conv.getId());
        AttachmentCleanupRecord existing = cleanupRecord("rec-lookup-ok", 0);
        existing.setConversationId(conv.getId());

        stubExpiredConversation(conv, msg);

        retentionService.cleanupExpiredConversations(50);

        org.mockito.Mockito.verifyNoInteractions(storagePort);

        when(attachmentCleanupRecordRepository
                .findTop100ByStatusOrderByLastAttemptAtAsc(
                        com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(existing));

        when(conversationRepository.existsById(conv.getId())).thenReturn(false);

        assertThat(retentionService.retryPendingAttachmentCleanups()).isEqualTo(1);
        assertThat(existing.getStatus().name()).isEqualTo("COMPLETED");

        verify(storagePort).delete(PUBLIC_ID);
        verify(attachmentCleanupRecordRepository).save(existing);
    }

    @Test
    void retryDoesNotDeleteAttachmentWhileConversationExists() {
        AttachmentCleanupRecord existing = cleanupRecord("rec-protected", 0);
        existing.setConversationId("conv-protected");

        when(attachmentCleanupRecordRepository
                .findTop100ByStatusOrderByLastAttemptAtAsc(
                        com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(existing));

        when(conversationRepository.existsById("conv-protected")).thenReturn(true);

        assertThat(retentionService.retryPendingAttachmentCleanups()).isZero();
        assertThat(existing.getAttempts()).isZero();
        assertThat(existing.getStatus().name()).isEqualTo("PENDING");

        org.mockito.Mockito.verifyNoInteractions(storagePort);
    }

    private static Conversation expiredConversation(String id) {
        Conversation conv = new Conversation();
        conv.setId(id);
        conv.setExpiresAt(NOW.minusSeconds(60));
        return conv;
    }

    private static Message messageWithAttachment(String messageId, String conversationId) {
        Message msg = new Message();
        msg.setId(messageId);
        msg.setConversationId(conversationId);
        msg.setAttachments(List.of(new MessageAttachment(
                "att-" + messageId, "/api/v1/messages/" + messageId + "/attachments/att-" + messageId,
                PUBLIC_ID, "photo.jpg", "image/jpeg", 1024)));
        return msg;
    }

    private static AttachmentCleanupRecord cleanupRecord(String id, int attempts) {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId(id);
        record.setPublicId(PUBLIC_ID);
        record.setConversationId("conv-f4");
        record.setAttempts(attempts);
        record.setStatus(AttachmentCleanupStatus.PENDING);
        return record;
    }

    private void stubExpiredConversation(Conversation conv, Message msg) {
        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue(conv.getId())).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus(conv.getId(), MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId(conv.getId())).thenReturn(List.of(msg));
    }
}
