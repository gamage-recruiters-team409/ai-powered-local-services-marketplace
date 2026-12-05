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
import static org.mockito.Mockito.when;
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
class ConcurrentCleanupTest {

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
    void concurrentExpiryRefreshMakesConversationIneligible() {
        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setExpiresAt(NOW.minusSeconds(60));
        conv.setCleanupState(ConversationCleanupState.ACTIVE);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-1")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-1", MessageStatus.HIDDEN)).thenReturn(false);

        // First findById (in claimForCleanup): return ACTIVE conversation
        // Second findById (in processClaimedConversation): return CLAIMED with refreshed expiry
        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-1")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                // claimForCleanup: return ACTIVE so claim succeeds
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
                conv.setExpiresAt(NOW.minusSeconds(60));
            } else if (call == 1) {
                // processClaimedConversation: simulate concurrent refresh
                conv.setCleanupState(ConversationCleanupState.CLAIMED);
                conv.setExpiresAt(NOW.plusSeconds(3600));
            }
            return Optional.of(conv);
        });

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(conv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
        assertThat(conv.getNextCleanupCheckAt()).isNotNull();
    }

    @Test
    void concurrentBookingLinkMakesConversationIneligible() {
        Conversation conv = new Conversation();
        conv.setId("conv-2");
        conv.setBookingId("booking-1");
        conv.setExpiresAt(NOW.minusSeconds(60));
        conv.setCleanupState(ConversationCleanupState.ACTIVE);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-2")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-2", MessageStatus.HIDDEN)).thenReturn(false);

        // First findById (claimForCleanup): ACTIVE; subsequent calls: CLAIMED
        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-2")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
            } else if (call == 1) {
                conv.setCleanupState(ConversationCleanupState.CLAIMED);
            }
            return Optional.of(conv);
        });

        // Booking status changes to open (PENDING_PROVIDER) after claim
        when(bookingFacade.getBookingParticipants("booking-1"))
                .thenReturn(new BookingParticipants("booking-1", null, "l1", "c1", "p1", BookingStatus.PENDING_PROVIDER, null, null));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(conv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
        assertThat(conv.getNextCleanupCheckAt()).isNotNull();
    }

    @Test
    void concurrentModerationFlagMakesConversationIneligible() {
        Conversation conv = new Conversation();
        conv.setId("conv-3");
        conv.setExpiresAt(NOW.minusSeconds(60));
        conv.setCleanupState(ConversationCleanupState.ACTIVE);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));

        // First findById (claimForCleanup): ACTIVE; subsequent calls: CLAIMED
        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-3")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
            } else if (call == 1) {
                conv.setCleanupState(ConversationCleanupState.CLAIMED);
            }
            return Optional.of(conv);
        });

        // Simulate concurrent moderation flag: message becomes flagged after claim
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-3")).thenReturn(true);
        when(messageRepository.existsByConversationIdAndStatus("conv-3", MessageStatus.HIDDEN)).thenReturn(false);

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(conv.isEvidenceRetained()).isTrue();
        assertThat(conv.getExpiresAt()).isNull();
        assertThat(conv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
    }

    @Test
    void concurrentModerationHideMakesConversationIneligible() {
        Conversation conv = new Conversation();
        conv.setId("conv-4");
        conv.setExpiresAt(NOW.minusSeconds(60));
        conv.setCleanupState(ConversationCleanupState.ACTIVE);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));

        // First findById (claimForCleanup): ACTIVE; subsequent calls: CLAIMED
        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-4")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
            } else if (call == 1) {
                conv.setCleanupState(ConversationCleanupState.CLAIMED);
            }
            return Optional.of(conv);
        });

        // Simulate concurrent moderation hide: message becomes hidden after claim
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-4")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-4", MessageStatus.HIDDEN)).thenReturn(true);

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
        assertThat(conv.isEvidenceRetained()).isTrue();
        assertThat(conv.getExpiresAt()).isNull();
        assertThat(conv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
    }

    @Test
    void claimReleasedByConcurrentOperationPreventsDeletion() {
        Conversation conv = new Conversation();
        conv.setId("conv-5");
        conv.setExpiresAt(NOW.minusSeconds(60));
        conv.setCleanupState(ConversationCleanupState.ACTIVE);

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-5")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-5", MessageStatus.HIDDEN)).thenReturn(false);

        // First findById (claimForCleanup): ACTIVE; second (processClaimedConversation): ACTIVE (released)
        java.util.concurrent.atomic.AtomicInteger findByIdCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(conversationRepository.findById("conv-5")).thenAnswer(inv -> {
            int call = findByIdCalls.getAndIncrement();
            if (call == 0) {
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
            } else if (call == 1) {
                // Simulate concurrent operation releasing claim before processClaimedConversation reads
                conv.setCleanupState(ConversationCleanupState.ACTIVE);
            }
            return Optional.of(conv);
        });

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isZero();
    }
}
