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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ConversationRetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @Mock private ConversationRepository conversationRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private BookingFacade bookingFacade;
    @Mock private MessagingStoragePort storagePort;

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
    }

    @Test
    void cleansExpiredUnbookedPreBookingConversationAndBestEffortDeletesAttachments() {
        Conversation expired = new Conversation();
        expired.setId("conv-old");
        expired.setExpiresAt(NOW.minusSeconds(60));

        Message msg = new Message();
        msg.setId("m-1");
        msg.setConversationId("conv-old");
        msg.setAttachments(List.of(new MessageAttachment("a1", "https://cdn/x.jpg", "pub-1", "x.jpg", "image/jpeg", 100)));

        when(conversationRepository.findByExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(expired));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-old")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-old", MessageStatus.HIDDEN)).thenReturn(false);
        when(messageRepository.findByConversationId("conv-old")).thenReturn(List.of(msg));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(storagePort).deleteBestEffort("pub-1");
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
        when(bookingFacade.getBookingParticipants("b-complete"))
                .thenReturn(new BookingParticipants("b-complete", null, "l1", "c1", "p1", BookingStatus.COMPLETED, null, null));

        int removed = retentionService.cleanupExpiredConversations(50);

        assertThat(removed).isEqualTo(1);
        verify(messageRepository).deleteByConversationId("conv-complete");
        verify(conversationRepository).delete(completedAndExpired);
    }
}
