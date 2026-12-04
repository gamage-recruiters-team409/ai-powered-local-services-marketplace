package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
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

/**
 * Enforces retention policies for messaging:
 * <ul>
 *   <li>Pre-booking conversations without a booking expire after 7 days (configurable).</li>
 *   <li>Booking-linked conversations are retained for 24 months after booking completion.</li>
 *   <li>Conversations containing flagged or hidden moderation evidence are never deleted by cleanup.</li>
 *   <li>Cleanup claims are atomic via {@code cleanupState} so concurrent runs cannot double-delete.</li>
 *   <li>Attachment deletions persist durable {@link AttachmentCleanupRecord} entries for retry.</li>
 *   <li>Protected/ineligible conversations are deferred via {@code nextCleanupCheckAt} so they
 *       do not block eligible conversations behind them in the candidate queue.</li>
 * </ul>
 */
@Service
public class ConversationRetentionService {

    public static final int DEFAULT_PRE_BOOKING_DAYS = 7;
    public static final int DEFAULT_BOOKING_RETENTION_MONTHS = 24;
    private static final Duration PROTECTED_DEFER_DURATION = Duration.ofHours(24);
    private static final int MAX_ATTACHMENT_CLEANUP_ATTEMPTS = 10;

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final BookingFacade bookingFacade;
    private final MessagingStoragePort storagePort;
    private final AttachmentCleanupRecordRepository attachmentCleanupRecordRepository;
    private final MongoTemplate mongoTemplate;
    private final int preBookingRetentionDays;
    private final int bookingRetentionMonths;
    private final Clock clock;

    @Autowired
    public ConversationRetentionService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            ObjectProvider<BookingFacade> bookingFacadeProvider,
            ObjectProvider<MessagingStoragePort> storagePortProvider,
            ObjectProvider<AttachmentCleanupRecordRepository> attachmentCleanupRecordRepositoryProvider,
            ObjectProvider<MongoTemplate> mongoTemplateProvider,
            @Value("${app.messaging.retention.pre-booking-days:" + DEFAULT_PRE_BOOKING_DAYS + "}") int preBookingRetentionDays,
            @Value("${app.messaging.retention.booking-months:" + DEFAULT_BOOKING_RETENTION_MONTHS + "}") int bookingRetentionMonths
    ) {
        this(
                conversationRepository,
                messageRepository,
                bookingFacadeProvider != null ? bookingFacadeProvider.getIfAvailable() : null,
                storagePortProvider != null ? storagePortProvider.getIfAvailable() : null,
                attachmentCleanupRecordRepositoryProvider != null
                        ? attachmentCleanupRecordRepositoryProvider.getIfAvailable() : null,
                mongoTemplateProvider != null ? mongoTemplateProvider.getIfAvailable() : null,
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
        this(conversationRepository, messageRepository, bookingFacade, storagePort, null, null,
                preBookingRetentionDays, bookingRetentionMonths, clock);
    }

    public ConversationRetentionService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            BookingFacade bookingFacade,
            MessagingStoragePort storagePort,
            AttachmentCleanupRecordRepository attachmentCleanupRecordRepository,
            MongoTemplate mongoTemplate,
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
        this.attachmentCleanupRecordRepository = attachmentCleanupRecordRepository;
        this.mongoTemplate = mongoTemplate;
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

    /**
     * Cleans up expired conversations in bounded batches.
     * <p>
     * Each candidate is atomically claimed via {@code cleanupState} before any destructive work.
     * Eligibility is re-checked on the claimed document. Protected conversations are deferred
     * via {@code nextCleanupCheckAt} so they do not starve eligible conversations.
     */
    public int cleanupExpiredConversations(int batchSize) {
        int safeBatch = Math.max(1, batchSize);
        Instant now = clock.instant();
        List<Conversation> candidates = conversationRepository
                .findByExpiresAtLessThanEqualOrderByExpiresAtAsc(now,
                        PageRequest.of(0, safeBatch, Sort.by(Sort.Direction.ASC, "expiresAt")));
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }

        int removedCount = 0;
        for (Conversation candidate : candidates) {
            if (candidate == null || candidate.getId() == null) {
                continue;
            }
            Conversation claimed = claimForCleanup(candidate.getId(), now);
            if (claimed == null) {
                continue;
            }
            try {
                if (processClaimedConversationAtomically(claimed, now)) {
                    removedCount++;
                }
            } finally {
                releaseClaimIfStillOwned(claimed.getId(), now);
            }
        }
        return removedCount;
    }

    /**
     * Retries pending attachment deletions that failed during conversation cleanup.
     * Called by the scheduled job alongside {@link #cleanupExpiredConversations}.
     */
    public int retryPendingAttachmentCleanups() {
        if (attachmentCleanupRecordRepository == null || storagePort == null) {
            return 0;
        }
        List<AttachmentCleanupRecord> pending = attachmentCleanupRecordRepository
                .findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus.PENDING);
        if (pending == null || pending.isEmpty()) {
            return 0;
        }
        int retried = 0;
        Instant now = clock.instant();
        for (AttachmentCleanupRecord record : pending) {
            if (record == null || record.getPublicId() == null || record.getPublicId().isBlank()) {
                continue;
            }
            if (record.getStatus() == AttachmentCleanupStatus.COMPLETED) {
                continue;
            }
            if (record.getAttempts() >= MAX_ATTACHMENT_CLEANUP_ATTEMPTS) {
                record.setStatus(AttachmentCleanupStatus.FAILED);
                record.setLastAttemptAt(now);
                attachmentCleanupRecordRepository.save(record);
                continue;
            }
            try {
                if (record.getConversationId() == null
                        || conversationRepository.existsById(record.getConversationId())) {
                    continue;
                }

                storagePort.delete(record.getPublicId());
                record.setStatus(AttachmentCleanupStatus.COMPLETED);
                record.setLastAttemptAt(now);
                attachmentCleanupRecordRepository.save(record);
                retried++;
            } catch (RuntimeException ex) {
                record.setAttempts(record.getAttempts() + 1);
                record.setLastAttemptAt(now);
                attachmentCleanupRecordRepository.save(record);
            }
        }
        return retried;
    }

    /**
     * Atomically claims a conversation for cleanup. Returns the claimed document or null
     * if another process already claimed it or it is no longer eligible.
     */
    private Conversation claimForCleanup(String conversationId, Instant now) {
        if (mongoTemplate == null) {
            Conversation conversation = conversationRepository.findById(conversationId).orElse(null);
            if (conversation == null || conversation.getCleanupState() == ConversationCleanupState.CLAIMED) {
                return null;
            }
            conversation.setCleanupState(ConversationCleanupState.CLAIMED);
            conversation.setCleanupClaimedAt(now);
            conversation.setUpdatedAt(now);
            return conversationRepository.save(conversation);
        }

        Query query = Query.query(Criteria.where("_id").is(conversationId)
                .and("cleanupState").ne(ConversationCleanupState.CLAIMED)
                .and("expiresAt").lte(now));
        Update update = new Update()
                .set("cleanupState", ConversationCleanupState.CLAIMED)
                .set("cleanupClaimedAt", now)
                .set("updatedAt", now);
        return mongoTemplate.findAndModify(
                query, update, FindAndModifyOptions.options().returnNew(true), Conversation.class);
    }

    /**
     * Releases the cleanup claim if the conversation still exists and was not deleted.
     * Called in a finally block so claims are never left dangling.
     */
    private void releaseClaimIfStillOwned(String conversationId, Instant now) {
        if (mongoTemplate == null) {
            conversationRepository.findById(conversationId).ifPresent(conversation -> {
                if (conversation.getCleanupState() == ConversationCleanupState.CLAIMED) {
                    conversation.setCleanupState(ConversationCleanupState.ACTIVE);
                    conversation.setCleanupClaimedAt(null);
                    conversation.setUpdatedAt(now);
                    conversationRepository.save(conversation);
                }
            });
            return;
        }
        Query query = Query.query(Criteria.where("_id").is(conversationId)
                .and("cleanupState").is(ConversationCleanupState.CLAIMED));
        Update update = new Update()
                .set("cleanupState", ConversationCleanupState.ACTIVE)
                .set("cleanupClaimedAt", null)
                .set("updatedAt", now);
        mongoTemplate.updateFirst(query, update, Conversation.class);
    }

    /**
     * Processes a claimed conversation: re-checks eligibility, deletes if safe,
     * or defers if protected.
     * <p>
     * Re-reads the conversation from the repository so concurrent activity
     * (message send, booking link, moderation flag/hide) that released the claim
     * and refreshed expiry is respected. If the claim was released or expiry
     * was extended, the conversation is deferred instead of deleted.
     */
    private MessagingTransactions messagingTransactions;

    @org.springframework.beans.factory.annotation.Autowired
    void configureMessagingTransactions(MessagingTransactions transactions) {
        this.messagingTransactions = transactions;
    }

    private boolean processClaimedConversationAtomically(
            Conversation conversation, Instant now) {
        if (messagingTransactions == null) {
            if (mongoTemplate != null
                    && !(mongoTemplate instanceof org.springframework.data.mongodb.core.MongoTemplate)) {
                throw new IllegalStateException("Messaging transaction support unavailable");
            }
            return processClaimedConversation(conversation, now);
        }
        return messagingTransactions.inTransaction(
                () -> processClaimedConversation(conversation, now));
    }

    private boolean processClaimedConversation(Conversation conversation, Instant now) {
        String conversationId = conversation.getId();

        Conversation fresh = conversationRepository.findById(conversationId).orElse(null);
        if (fresh == null) {
            return false;
        }
        if (fresh.getCleanupState() != ConversationCleanupState.CLAIMED) {
            return false;
        }
        if (fresh.getExpiresAt() == null || fresh.getExpiresAt().isAfter(now)) {
            deferProtectedConversation(fresh, now);
            return false;
        }
        conversation = fresh;

        if (conversation.isEvidenceRetained() || hasModerationEvidence(conversationId)) {
            conversation.setEvidenceRetained(true);
            conversation.setExpiresAt(null);
            conversation.setCleanupState(ConversationCleanupState.ACTIVE);
            conversation.setCleanupClaimedAt(null);
            conversation.setNextCleanupCheckAt(null);
            conversation.setUpdatedAt(now);
            conversationRepository.save(conversation);
            return false;
        }

        if (!canSafelyDeleteBookedConversation(conversation, now)) {
            deferProtectedConversation(conversation, now);
            return false;
        }

        if (!claimStillHeld(conversation)) {
            return false;
        }

        persistAttachmentCleanupRecords(conversationId);
        messageRepository.deleteByConversationId(conversationId);

        if (!deleteConversationIfClaimHeld(conversation)) {
            throw new IllegalStateException(
                    "Cleanup claim lost before conversation deletion");
        }

        return true;
    }

    /**
     * Verifies the cleanup claim is still held for the same claim token
     * ({@code cleanupState=CLAIMED} and matching {@code cleanupClaimedAt})
     * immediately before any destructive work. If a concurrent message send,
     * booking link, or moderation action released the claim, this returns false
     * and no messages or attachments are deleted.
     */
    private boolean claimStillHeld(Conversation conversation) {
        String conversationId = conversation.getId();
        Instant claimedAt = conversation.getCleanupClaimedAt();
        if (mongoTemplate != null) {
            Query query = Query.query(Criteria.where("_id").is(conversationId)
                    .and("cleanupState").is(ConversationCleanupState.CLAIMED)
                    .and("cleanupClaimedAt").is(claimedAt));
            return mongoTemplate.exists(query, Conversation.class);
        }
        return conversationRepository.findById(conversationId)
                .map(c -> c.getCleanupState() == ConversationCleanupState.CLAIMED
                        && Objects.equals(c.getCleanupClaimedAt(), claimedAt))
                .orElse(false);
    }

    /**
     * Deletes the conversation only if the cleanup claim is still held for the
     * same claim token. Uses a conditional {@code remove} so a claim released
     * between the pre-delete check and this delete cannot cause deletion.
     */
    private boolean deleteConversationIfClaimHeld(Conversation conversation) {
        String conversationId = conversation.getId();
        Instant claimedAt = conversation.getCleanupClaimedAt();
        if (mongoTemplate != null) {
            Query query = Query.query(Criteria.where("_id").is(conversationId)
                    .and("cleanupState").is(ConversationCleanupState.CLAIMED)
                    .and("cleanupClaimedAt").is(claimedAt));
            DeleteResult result = mongoTemplate.remove(query, Conversation.class);
            return result != null && result.getDeletedCount() == 1;
        }
        boolean stillHeld = conversationRepository.findById(conversationId)
                .map(c -> c.getCleanupState() == ConversationCleanupState.CLAIMED
                        && Objects.equals(c.getCleanupClaimedAt(), claimedAt))
                .orElse(false);
        if (!stillHeld) {
            return false;
        }
        conversationRepository.delete(conversation);
        return true;
    }

    /**
     * Defers a protected/ineligible conversation so it does not block the cleanup queue.
     */
    private void deferProtectedConversation(Conversation conversation, Instant now) {
        conversation.setCleanupState(ConversationCleanupState.ACTIVE);
        conversation.setCleanupClaimedAt(null);
        conversation.setNextCleanupCheckAt(now.plus(PROTECTED_DEFER_DURATION));
        conversation.setUpdatedAt(now);
        conversationRepository.save(conversation);
    }

    /**
     * Persists durable cleanup records for all attachments before message deletion.
     * Records are removed only after confirmed Cloudinary deletion.
     */
    private void persistAttachmentCleanupRecords(String conversationId) {
        if (attachmentCleanupRecordRepository == null || storagePort == null) {
            return;
        }
        List<Message> messages = messageRepository.findByConversationId(conversationId);
        if (messages == null || messages.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (Message message : messages) {
            if (message == null || message.getAttachments().isEmpty()) {
                continue;
            }
            for (MessageAttachment attachment : message.getAttachments()) {
                if (attachment == null || attachment.getPublicId() == null || attachment.getPublicId().isBlank()) {
                    continue;
                }
                AttachmentCleanupRecord record = new AttachmentCleanupRecord();
                record.setPublicId(attachment.getPublicId());
                record.setConversationId(conversationId);
                record.setAttempts(0);
                record.setLastAttemptAt(now);
                record.setStatus(AttachmentCleanupStatus.PENDING);
                attachmentCleanupRecordRepository.save(record);
            }
        }
    }

    /**
     * Deletes attachments with durable retry. On failure, keeps the cleanup record
     * and increments attempts so the scheduler can retry later.
     */
    private void deleteAttachmentsWithRetry(String conversationId) {
        if (storagePort == null) {
            return;
        }
        List<Message> messages = messageRepository.findByConversationId(conversationId);
        if (messages == null || messages.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (Message message : messages) {
            if (message == null || message.getAttachments().isEmpty()) {
                continue;
            }
            for (MessageAttachment attachment : message.getAttachments()) {
                if (attachment == null || attachment.getPublicId() == null || attachment.getPublicId().isBlank()) {
                    continue;
                }
                try {
                    storagePort.delete(attachment.getPublicId());
                    removeCleanupRecord(attachment.getPublicId());
                } catch (RuntimeException ex) {
                    incrementCleanupRecordAttempts(attachment.getPublicId(), conversationId, now);
                }
            }
        }
    }

    private void removeCleanupRecord(String publicId) {
        if (attachmentCleanupRecordRepository == null) {
            return;
        }
        attachmentCleanupRecordRepository.findFirstByPublicIdOrderByLastAttemptAtDesc(publicId)
                .ifPresent(attachmentCleanupRecordRepository::delete);
    }

    private void incrementCleanupRecordAttempts(String publicId, String conversationId, Instant now) {
        if (attachmentCleanupRecordRepository == null) {
            return;
        }
        attachmentCleanupRecordRepository.findFirstByPublicIdOrderByLastAttemptAtDesc(publicId)
                .ifPresent(record -> {
                    record.setAttempts(record.getAttempts() + 1);
                    record.setLastAttemptAt(now);
                    attachmentCleanupRecordRepository.save(record);
                });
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
}
