package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ConversationCleanupState;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.repository.AttachmentCleanupRecordRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProtectedBatchCleanupTest {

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
                conversationRepository, messageRepository, bookingFacade, storagePort,
                attachmentCleanupRecordRepository, null, 7, 24, Clock.fixed(NOW, ZoneOffset.UTC));
        when(conversationRepository.save(any(Conversation.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void fullBatchOfProtectedConversationsDoesNotBlockEligibleBeyondBatch() {
        // Create 3 protected conversations (open bookings) and 1 eligible expired conversation
        Conversation protected1 = new Conversation();
        protected1.setId("conv-p1");
        protected1.setBookingId("b-open-1");
        protected1.setExpiresAt(NOW.minusSeconds(60));
        protected1.setCleanupState(ConversationCleanupState.ACTIVE);

        Conversation protected2 = new Conversation();
        protected2.setId("conv-p2");
        protected2.setBookingId("b-open-2");
        protected2.setExpiresAt(NOW.minusSeconds(60));
        protected2.setCleanupState(ConversationCleanupState.ACTIVE);

        Conversation protected3 = new Conversation();
        protected3.setId("conv-p3");
        protected3.setBookingId("b-open-3");
        protected3.setExpiresAt(NOW.minusSeconds(60));
        protected3.setCleanupState(ConversationCleanupState.ACTIVE);

        Conversation eligible = new Conversation();
        eligible.setId("conv-eligible");
        eligible.setExpiresAt(NOW.minusSeconds(60));
        eligible.setCleanupState(ConversationCleanupState.ACTIVE);

        // First run: batch size 3 returns only protected conversations
        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(protected1, protected2, protected3))
                .thenReturn(List.of(eligible));

        when(conversationRepository.findById("conv-p1")).thenReturn(Optional.of(protected1));
        when(conversationRepository.findById("conv-p2")).thenReturn(Optional.of(protected2));
        when(conversationRepository.findById("conv-p3")).thenReturn(Optional.of(protected3));
        when(conversationRepository.findById("conv-eligible")).thenReturn(Optional.of(eligible));

        when(messageRepository.existsByConversationIdAndFlaggedTrue(any())).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus(any(), eq(MessageStatus.HIDDEN))).thenReturn(false);

        when(bookingFacade.getBookingParticipants("b-open-1"))
                .thenReturn(new BookingParticipants("b-open-1", null, "l1", "c1", "p1", BookingStatus.CONFIRMED, null, null));
        when(bookingFacade.getBookingParticipants("b-open-2"))
                .thenReturn(new BookingParticipants("b-open-2", null, "l1", "c1", "p1", BookingStatus.PENDING_PROVIDER, null, null));
        when(bookingFacade.getBookingParticipants("b-open-3"))
                .thenReturn(new BookingParticipants("b-open-3", null, "l1", "c1", "p1", BookingStatus.DISPUTED, null, null));

        // First run: only protected conversations processed, none deleted
        int removed1 = retentionService.cleanupExpiredConversations(3);
        assertThat(removed1).isZero();
        assertThat(protected1.getNextCleanupCheckAt()).isNotNull();
        assertThat(protected2.getNextCleanupCheckAt()).isNotNull();
        assertThat(protected3.getNextCleanupCheckAt()).isNotNull();

        // Second run: eligible conversation is now at front of queue
        int removed2 = retentionService.cleanupExpiredConversations(3);
        assertThat(removed2).isEqualTo(1);
        verify(messageRepository).deleteByConversationId("conv-eligible");
        verify(conversationRepository).delete(eligible);

        // Protected conversations were never deleted
        verify(messageRepository, never()).deleteByConversationId("conv-p1");
        verify(messageRepository, never()).deleteByConversationId("conv-p2");
        verify(messageRepository, never()).deleteByConversationId("conv-p3");
        verify(conversationRepository, never()).delete(protected1);
        verify(conversationRepository, never()).delete(protected2);
        verify(conversationRepository, never()).delete(protected3);
    }

    @Test
    void deferredProtectedConversationsAreSkippedInNextRun() {
        Conversation protectedConv = new Conversation();
        protectedConv.setId("conv-deferred");
        protectedConv.setBookingId("b-open");
        protectedConv.setExpiresAt(NOW.minusSeconds(60));
        protectedConv.setCleanupState(ConversationCleanupState.ACTIVE);
        protectedConv.setNextCleanupCheckAt(NOW.plusSeconds(86400)); // deferred 24h

        // Query should not return deferred conversations (nextCleanupCheckAt > now)
        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of());

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        verify(messageRepository, never()).deleteByConversationId(any());
        verify(conversationRepository, never()).delete(any());
    }
}
