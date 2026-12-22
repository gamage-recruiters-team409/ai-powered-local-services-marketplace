package com.gamagerecruiters.marketplace.modules.messaging.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job enforcing conversation retention (7 days for unbooked pre-booking inquiries,
 * 24 months after booking completion) while preserving flagged/hidden moderation evidence.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(
        name = "app.messaging.retention.cleanup-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ConversationCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(ConversationCleanupJob.class);

    private final ConversationRetentionService retentionService;
    private final int batchSize;

    public ConversationCleanupJob(
            ConversationRetentionService retentionService,
            @Value("${app.messaging.retention.cleanup-batch-size:50}") int batchSize
    ) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("app.messaging.retention.cleanup-batch-size must be at least 1");
        }
        this.retentionService = retentionService;
        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${app.messaging.retention.cleanup-interval:PT1H}",
            initialDelayString = "${app.messaging.retention.cleanup-initial-delay:PT2M}"
    )
    public void run() {
        try {
            int removed = retentionService.cleanupExpiredConversations(batchSize);
            if (removed > 0) {
                log.info("event=MESSAGING_RETENTION_CLEANUP_RUN removedConversations={}", removed);
            }
        } catch (RuntimeException ex) {
            log.warn("event=MESSAGING_RETENTION_CLEANUP_FAILED cause={}", ex.getClass().getSimpleName());
        }
        try {
            int retried = retentionService.retryPendingAttachmentCleanups();
            if (retried > 0) {
                log.info("event=MESSAGING_ATTACHMENT_CLEANUP_RETRY_RUN retried={}", retried);
            }
        } catch (RuntimeException ex) {
            log.warn("event=MESSAGING_ATTACHMENT_CLEANUP_RETRY_FAILED cause={}", ex.getClass().getSimpleName());
        }
    }
}
