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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupRecord;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ConversationCleanupState;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.repository.AttachmentCleanupRecordRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.mongodb.client.result.DeleteResult;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ConversationRetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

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
                conversationRepository,
                messageRepository,
                bookingFacade,
                storagePort,
                7,
                24,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        when(conversationRepository.save(any(Conversation.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void cleansExpiredUnbookedPreBookingConversationWithoutPrematureAttachmentDeletion() {
        Conversation expired = new Conversation();
        expired.setId("conv-old");
        expired.setExpiresAt(NOW.minusSeconds(60));

        Message msg = new Message();
        msg.setId("m-1");
        msg.setConversationId("conv-old");
        msg.setAttachments(List.of(new MessageAttachment("a1", "https://cdn/x.jpg", "pub-1", "x.jpg", "image/jpeg", 100)));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(expired));
        when(conversationRepository.findById("conv-old")).thenReturn(Optional.of(expired));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-old")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-old", MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId("conv-old")).thenReturn(List.of(msg));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        org.mockito.Mockito.verifyNoInteractions(storagePort);
        verify(messageRepository).deleteByConversationId("conv-old");
        verify(conversationRepository).delete(expired);
    }

    @Test
    void preservesFlaggedOrHiddenConversationsAsModerationEvidence() {
        Conversation flaggedConv = new Conversation();
        flaggedConv.setId("conv-flagged");
        flaggedConv.setExpiresAt(NOW.minusSeconds(60));

        Conversation hiddenConv = new Conversation();
        hiddenConv.setId("conv-hidden");
        hiddenConv.setExpiresAt(NOW.minusSeconds(60));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(flaggedConv, hiddenConv));
        when(conversationRepository.findById("conv-flagged")).thenReturn(Optional.of(flaggedConv));
        when(conversationRepository.findById("conv-hidden")).thenReturn(Optional.of(hiddenConv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-flagged")).thenReturn(true);
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-hidden")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-hidden", MessageStatus.HIDDEN)).thenReturn(true);

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(flaggedConv.isEvidenceRetained()).isTrue();
        assertThat(flaggedConv.getExpiresAt()).isNull();
        assertThat(hiddenConv.isEvidenceRetained()).isTrue();
        assertThat(hiddenConv.getExpiresAt()).isNull();
        verify(messageRepository, never()).deleteByConversationId(any());
        verify(conversationRepository, never()).delete(any());
    }

    @Test
    void computesAccuratePreBooking7DayAndBooking24MonthRetentionDates() {
        Instant base = Instant.parse("2026-01-15T12:00:00Z");
        assertThat(retentionService.computePreBookingExpiry(base)).isEqualTo(Instant.parse("2026-01-22T12:00:00Z"));
        assertThat(retentionService.computeBookingCompletionExpiry(base)).isEqualTo(Instant.parse("2028-01-15T12:00:00Z"));
    }

    @Test
    void skipsDisputedBookingsEvenIfExpiryTimestampWasReached() {
        Conversation disputed = new Conversation();
        disputed.setId("conv-dispute");
        disputed.setBookingId("b-dispute");
        disputed.setExpiresAt(NOW.minusSeconds(60));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(disputed));
        when(conversationRepository.findById("conv-dispute")).thenReturn(Optional.of(disputed));
        when(bookingFacade.getBookingParticipants("b-dispute"))
                .thenReturn(new BookingParticipants("b-dispute", null, "l1", "c1", "p1", BookingStatus.DISPUTED, null, null));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        verify(messageRepository, never()).deleteByConversationId("conv-dispute");
    }

    @Test
    void deletesCompletedBookingConversationOnlyOnce24MonthsRetentionElapses() {
        Conversation completedAndExpired = new Conversation();
        completedAndExpired.setId("conv-complete");
        completedAndExpired.setBookingId("b-complete");
        completedAndExpired.setBookingCompletedAt(NOW.minusSeconds(60L * 60 * 24 * 800));
        completedAndExpired.setExpiresAt(NOW.minusSeconds(60));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(completedAndExpired));
        when(conversationRepository.findById("conv-complete")).thenReturn(Optional.of(completedAndExpired));
        when(bookingFacade.getBookingParticipants("b-complete"))
                .thenReturn(new BookingParticipants("b-complete", null, "l1", "c1", "p1", BookingStatus.COMPLETED, null, null));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(messageRepository).deleteByConversationId("conv-complete");
        verify(conversationRepository).delete(completedAndExpired);
    }

    @Test
    void skipsAlreadyClaimedConversation() {
        Conversation claimed = new Conversation();
        claimed.setId("conv-claimed");
        claimed.setExpiresAt(NOW.minusSeconds(60));
        claimed.setCleanupState(ConversationCleanupState.CLAIMED);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(claimed));
        when(conversationRepository.findById("conv-claimed")).thenReturn(Optional.of(claimed));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        verify(messageRepository, never()).deleteByConversationId("conv-claimed");
        verify(conversationRepository, never()).delete(claimed);
    }

    @Test
    void defersProtectedConversationWithNextCleanupCheckAt() {
        Conversation protectedConv = new Conversation();
        protectedConv.setId("conv-protected");
        protectedConv.setBookingId("b-open");
        protectedConv.setExpiresAt(NOW.minusSeconds(60));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(protectedConv));
        when(conversationRepository.findById("conv-protected")).thenReturn(Optional.of(protectedConv));
        when(bookingFacade.getBookingParticipants("b-open"))
                .thenReturn(new BookingParticipants("b-open", null, "l1", "c1", "p1", BookingStatus.CONFIRMED, null, null));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(protectedConv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
        assertThat(protectedConv.getNextCleanupCheckAt()).isNotNull();
        assertThat(protectedConv.getNextCleanupCheckAt()).isAfter(NOW);
        verify(messageRepository, never()).deleteByConversationId("conv-protected");
    }

    @Test
    void persistsAttachmentCleanupRecordBeforeDeletion() {
        Conversation expired = new Conversation();
        expired.setId("conv-att");
        expired.setExpiresAt(NOW.minusSeconds(60));

        Message msg = new Message();
        msg.setId("m-att");
        msg.setConversationId("conv-att");
        msg.setAttachments(List.of(new MessageAttachment("a1", "https://cdn/x.jpg", "pub-1", "x.jpg", "image/jpeg", 100)));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(expired));
        when(conversationRepository.findById("conv-att")).thenReturn(Optional.of(expired));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-att")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-att", MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId("conv-att")).thenReturn(List.of(msg));
        when(attachmentCleanupRecordRepository.save(any(AttachmentCleanupRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, null, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(attachmentCleanupRecordRepository).save(argThat(r ->
                "pub-1".equals(r.getPublicId()) && "conv-att".equals(r.getConversationId())));
    }

    @Test
    void cleanupAbortsWhenClaimReleasedBetweenClaimAndDelete() {
        Conversation conv = new Conversation();
        conv.setId("conv-release");
        conv.setExpiresAt(NOW.minusSeconds(60));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-release")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-release", MessageStatus.HIDDEN)).thenReturn(false);

        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-release")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                // claimForCleanup: ACTIVE so the claim succeeds
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
                conv.setExpiresAt(NOW.minusSeconds(60));
            } else if (call == 1) {
                // processClaimedConversation re-read: still CLAIMED with our claim token
                conv.setCleanupState(ConversationCleanupState.CLAIMED);
                conv.setCleanupClaimedAt(NOW);
                conv.setExpiresAt(NOW.minusSeconds(60));
            } else {
                // claimStillHeld / later reads: claim was released by a concurrent message send
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
                conv.setCleanupClaimedAt(null);
            }
            return Optional.of(conv);
        });

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        verify(messageRepository, never()).deleteByConversationId("conv-release");
        verify(conversationRepository, never()).delete(any(Conversation.class));
        verify(storagePort, never()).delete(any());
    }

    @Test
    void cleanupUsesConditionalClaimCheckAndDeleteOnAtomicPath() {
        Conversation claimed = new Conversation();
        claimed.setId("conv-atomic");
        claimed.setExpiresAt(NOW.minusSeconds(60));
        claimed.setCleanupState(ConversationCleanupState.CLAIMED);
        claimed.setCleanupClaimedAt(NOW);

        Conversation fresh = new Conversation();
        fresh.setId("conv-atomic");
        fresh.setExpiresAt(NOW.minusSeconds(60));
        fresh.setCleanupState(ConversationCleanupState.CLAIMED);
        fresh.setCleanupClaimedAt(NOW);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(claimed));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(claimed);
        when(conversationRepository.findById("conv-atomic")).thenReturn(Optional.of(fresh));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-atomic")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-atomic", MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId("conv-atomic")).thenReturn(List.of());
        when(mongoTemplate.exists(any(Query.class), eq(Conversation.class))).thenReturn(true);
        when(mongoTemplate.remove(any(Query.class), eq(Conversation.class)))
                .thenReturn(DeleteResult.acknowledged(1));

        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, mongoTemplate, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(mongoTemplate).exists(any(Query.class), eq(Conversation.class));
        verify(mongoTemplate).remove(any(Query.class), eq(Conversation.class));
        verify(messageRepository).deleteByConversationId("conv-atomic");
        verify(conversationRepository, never()).delete(any(Conversation.class));
    }

    @Test
    void cleanupAbortsOnAtomicPathWhenClaimCheckFails() {
        Conversation claimed = new Conversation();
        claimed.setId("conv-atomic-abort");
        claimed.setExpiresAt(NOW.minusSeconds(60));
        claimed.setCleanupState(ConversationCleanupState.CLAIMED);
        claimed.setCleanupClaimedAt(NOW);

        Conversation fresh = new Conversation();
        fresh.setId("conv-atomic-abort");
        fresh.setExpiresAt(NOW.minusSeconds(60));
        fresh.setCleanupState(ConversationCleanupState.CLAIMED);
        fresh.setCleanupClaimedAt(NOW);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(claimed));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(claimed);
        when(conversationRepository.findById("conv-atomic-abort")).thenReturn(Optional.of(fresh));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-atomic-abort")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-atomic-abort", MessageStatus.HIDDEN)).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq(Conversation.class))).thenReturn(false);

        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, mongoTemplate, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        verify(messageRepository, never()).deleteByConversationId("conv-atomic-abort");
        verify(mongoTemplate, never()).remove(any(Query.class), eq(Conversation.class));
    }

    @Test
    void retriesFailedAttachmentDeletion() {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId("rec-1");
        record.setPublicId("pub-fail");
        record.setConversationId("conv-fail");
        record.setAttempts(0);
        record.setStatus(AttachmentCleanupStatus.PENDING);

        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(record));
        doThrow(new RuntimeException("Cloudinary down")).when(storagePort).delete("pub-fail");
        when(attachmentCleanupRecordRepository.save(any(AttachmentCleanupRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, mongoTemplate, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isZero();
        assertThat(record.getAttempts()).isEqualTo(1);
        assertThat(record.getStatus()).isEqualTo(AttachmentCleanupStatus.PENDING);
    }

    @Test
    void marksAttachmentCleanupRecordCompletedOnSuccessfulRetry() {
        AttachmentCleanupRecord record = new AttachmentCleanupRecord();
        record.setId("rec-2");
        record.setPublicId("pub-ok");
        record.setConversationId("conv-ok");
        record.setAttempts(1);
        record.setStatus(AttachmentCleanupStatus.PENDING);

        when(attachmentCleanupRecordRepository.findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING))
                .thenReturn(List.of(record));
        when(attachmentCleanupRecordRepository.save(any(AttachmentCleanupRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, mongoTemplate, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));

        int retried = retentionService.retryPendingAttachmentCleanups();

        assertThat(retried).isEqualTo(1);
        assertThat(record.getStatus()).isEqualTo(AttachmentCleanupStatus.COMPLETED);
    }
}
