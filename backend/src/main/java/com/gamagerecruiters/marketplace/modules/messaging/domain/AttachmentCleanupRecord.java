package com.gamagerecruiters.marketplace.modules.messaging.domain;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Durable retry record retained until the protected cloud asset is confirmed deleted. */
@Document(collection = "messaging_attachment_cleanup")
public class AttachmentCleanupRecord {
    @Id private String id;
    private String publicId;
    private String conversationId;
    private int attempts;
    private Instant lastAttemptAt;
    private AttachmentCleanupStatus status = AttachmentCleanupStatus.PENDING;
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getPublicId() { return publicId; }
    public void setPublicId(String publicId) { this.publicId = publicId; }
    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public Instant getLastAttemptAt() { return lastAttemptAt; }
    public void setLastAttemptAt(Instant lastAttemptAt) { this.lastAttemptAt = lastAttemptAt; }
    public AttachmentCleanupStatus getStatus() { return status == null ? AttachmentCleanupStatus.PENDING : status; }
    public void setStatus(AttachmentCleanupStatus status) { this.status = status == null ? AttachmentCleanupStatus.PENDING : status; }
}
