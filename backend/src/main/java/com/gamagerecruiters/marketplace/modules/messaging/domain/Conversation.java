package com.gamagerecruiters.marketplace.modules.messaging.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "conversations")
public class Conversation {

    @Id
    private String id;
    private String chatKey;
    private String bookingId;
    private String seriesId;
    private String listingId;
    private String customerId;
    private String providerId;
    private Instant lastMessageAt;
    private Instant createdAt;
    private Instant updatedAt;

    @Version
    private Long version;

    private String initiationSource;
    private Instant linkedToBookingAt;
    private Instant bookingCompletedAt;
    private Instant expiresAt;
    private boolean evidenceRetained;
    private ConversationCleanupState cleanupState = ConversationCleanupState.ACTIVE;
    private Instant cleanupClaimedAt;
    private String cleanupClaimToken;
    private Instant nextCleanupCheckAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getChatKey() { return chatKey; }
    public void setChatKey(String chatKey) { this.chatKey = chatKey; }
    public String getBookingId() { return bookingId; }
    public void setBookingId(String bookingId) { this.bookingId = bookingId; }
    public String getSeriesId() { return seriesId; }
    public void setSeriesId(String seriesId) { this.seriesId = seriesId; }
    public String getListingId() { return listingId; }
    public void setListingId(String listingId) { this.listingId = listingId; }
    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }
    public String getProviderId() { return providerId; }
    public void setProviderId(String providerId) { this.providerId = providerId; }
    public Instant getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public String getInitiationSource() { return initiationSource; }
    public void setInitiationSource(String initiationSource) { this.initiationSource = initiationSource; }
    public Instant getLinkedToBookingAt() { return linkedToBookingAt; }
    public void setLinkedToBookingAt(Instant linkedToBookingAt) { this.linkedToBookingAt = linkedToBookingAt; }
    public Instant getBookingCompletedAt() { return bookingCompletedAt; }
    public void setBookingCompletedAt(Instant bookingCompletedAt) { this.bookingCompletedAt = bookingCompletedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public boolean isEvidenceRetained() { return evidenceRetained; }
    public void setEvidenceRetained(boolean evidenceRetained) { this.evidenceRetained = evidenceRetained; }
    public ConversationCleanupState getCleanupState() { return cleanupState == null ? ConversationCleanupState.ACTIVE : cleanupState; }
    public void setCleanupState(ConversationCleanupState cleanupState) { this.cleanupState = cleanupState == null ? ConversationCleanupState.ACTIVE : cleanupState; }
    public String getCleanupClaimToken() { return cleanupClaimToken; }
    public void setCleanupClaimToken(String cleanupClaimToken) { this.cleanupClaimToken = cleanupClaimToken; }
    public Instant getCleanupClaimedAt() { return cleanupClaimedAt; }
    public void setCleanupClaimedAt(Instant cleanupClaimedAt) { this.cleanupClaimedAt = cleanupClaimedAt; }
    public Instant getNextCleanupCheckAt() { return nextCleanupCheckAt; }
    public void setNextCleanupCheckAt(Instant nextCleanupCheckAt) { this.nextCleanupCheckAt = nextCleanupCheckAt; }
}
