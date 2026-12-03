package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;

/**
 * Enforces retention policies for messaging:
 * <ul>
 *   <li>Pre-booking conversations without a booking expire after 7 days (configurable).</li>
 *   <li>Booking-linked conversations are retained for 24 months after booking completion.</li>
 *   <li>Conversations containing flagged or hidden moderation evidence are never deleted by cleanup.</li>
 * </ul>
 */
@Service
public class ConversationRetentionService {

    public static final int DEFAULT_PRE_BOOKING_DAYS = 7;
    public static final int DEFAULT_BOOKING_RETENTION_MONTHS = 24;

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final BookingFacade bookingFacade;
    private final MessagingStoragePort storagePort;
    private final int preBookingRetentionDays;
    private final int bookingRetentionMonths;
    private final Clock clock;

    @Autowired
    public ConversationRetentionService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            ObjectProvider<BookingFacade> bookingFacadeProvider,
            ObjectProvider<MessagingStoragePort> storagePortProvider,
            @Value("${app.messaging.retention.pre-booking-days:" + DEFAULT_PRE_BOOKING_DAYS + "}") int preBookingRetentionDays,
            @Value("${app.messaging.retention.booking-months:" + DEFAULT_BOOKING_RETENTION_MONTHS + "}") int bookingRetentionMonths
    ) {
        this(
                conversationRepository,
                messageRepository,
                bookingFacadeProvider != null ? bookingFacadeProvider.getIfAvailable() : null,
                storagePortProvider != null ? storagePortProvider.getIfAvailable() : null,
                preBookingRetentionDays,
                bookingRetentionMonths,
                Clock.systemUTC()
        );
    }

    public ConversationRetentionService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            BookingFacade bookingFacade,
            MessagingStoragePort storagePort,
            int preBookingRetentionDays,
            int bookingRetentionMonths,
            Clock clock
    ) {
        if (preBookingRetentionDays < 1) {
            throw new IllegalArgumentException("app.messaging.retention.pre-booking-days must be at least 1");
        }
        if (bookingRetentionMonths < 1) {
            throw new IllegalArgumentException("app.messaging.retention.booking-months must be at least 1");
        }
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.bookingFacade = bookingFacade;
        this.storagePort = storagePort;
        this.preBookingRetentionDays = preBookingRetentionDays;
        this.bookingRetentionMonths = bookingRetentionMonths;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public int getPreBookingRetentionDays() {
        return preBookingRetentionDays;
    }

    public int getBookingRetentionMonths() {
        return bookingRetentionMonths;
    }

    public Instant computePreBookingExpiry(Instant referenceTime) {
        Instant base = referenceTime != null ? referenceTime : clock.instant();
        return base.plus(Duration.ofDays(preBookingRetentionDays));
    }

    public Instant computeBookingCompletionExpiry(Instant completedAt) {
        Instant base = completedAt != null ? completedAt : clock.instant();
        return ZonedDateTime.ofInstant(base, ZoneOffset.UTC)
                .plusMonths(bookingRetentionMonths)
                .toInstant();
    }

    public boolean hasModerationEvidence(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return false;
        }
        return messageRepository.existsByConversationIdAndFlaggedTrue(conversationId)
                || messageRepository.existsByConversationIdAndStatus(conversationId, MessageStatus.HIDDEN);
    }

    public int cleanupExpiredConversations(int batchSize) {
        int safeBatch = Math.max(1, batchSize);
        Instant now = clock.instant();
        List<Conversation> candidates = conversationRepository
                .findByExpiresAtLessThanEqualOrderByExpiresAtAsc(now, PageRequest.of(0, safeBatch));
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }

        int removedCount = 0;
        for (Conversation conversation : candidates) {
            if (conversation == null || conversation.getId() == null) {
                continue;
            }
            if (conversation.isEvidenceRetained() || hasModerationEvidence(conversation.getId())) {
                conversation.setEvidenceRetained(true);
                conversation.setExpiresAt(null);
                conversation.setUpdatedAt(now);
                conversationRepository.save(conversation);
                continue;
            }

            if (!canSafelyDeleteBookedConversation(conversation, now)) {
                continue;
            }

            deleteAttachmentsBestEffort(conversation.getId());
            messageRepository.deleteByConversationId(conversation.getId());
            conversationRepository.delete(conversation);
            removedCount++;
        }
        return removedCount;
    }

    private boolean canSafelyDeleteBookedConversation(Conversation conversation, Instant now) {
        String bookingId = conversation.getBookingId();
        if (bookingId == null || bookingId.isBlank()) {
            return true;
        }
        if (bookingFacade == null) {
            return conversation.getBookingCompletedAt() != null
                    && conversation.getExpiresAt() != null
                    && !conversation.getExpiresAt().isAfter(now);
        }

        BookingParticipants participants;
        try {
            participants = bookingFacade.getBookingParticipants(bookingId);
        } catch (ResourceNotFoundException missing) {
            return conversation.getExpiresAt() != null && !conversation.getExpiresAt().isAfter(now);
        } catch (RuntimeException unavailable) {
            return false;
        }

        BookingStatus status = participants != null ? participants.status() : null;
        if (status == null) {
            return false;
        }
        if (status == BookingStatus.DISPUTED || status.isOpen()) {
            return false;
        }
        if (status == BookingStatus.COMPLETED && conversation.getBookingCompletedAt() == null) {
            Instant extendedExpiry = computeBookingCompletionExpiry(now);
            conversation.setBookingCompletedAt(now);
            conversation.setExpiresAt(extendedExpiry);
            conversation.setUpdatedAt(now);
            conversationRepository.save(conversation);
            return false;
        }
        return conversation.getExpiresAt() != null && !conversation.getExpiresAt().isAfter(now);
    }

    private void deleteAttachmentsBestEffort(String conversationId) {
        if (storagePort == null) {
            return;
        }
        List<Message> messages = messageRepository.findByConversationId(conversationId);
        if (messages == null || messages.isEmpty()) {
            return;
        }
        for (Message message : messages) {
            if (message == null || message.getAttachments().isEmpty()) {
                continue;
            }
            for (MessageAttachment attachment : message.getAttachments()) {
                if (attachment != null && attachment.getPublicId() != null) {
                    storagePort.deleteBestEffort(attachment.getPublicId());
                }
            }
        }
    }
}
