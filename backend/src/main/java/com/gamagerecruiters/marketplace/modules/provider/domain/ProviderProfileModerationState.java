
package com.gamagerecruiters.marketplace.modules.provider.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Moderation metadata is stored separately from ProviderProfile.
 *
 * This prevents normal provider profile updates, image changes,
 * payout updates, and voluntary pause/reactivate operations
 * from accidentally overriding a moderation takedown.
 *
 * The document ID is the ProviderProfile MongoDB document ID,
 * NOT the provider user ID.
 */
@Document(collection = "provider_profile_moderation_states")
public class ProviderProfileModerationState {

    @Id
    private String profileId;

    private ProviderProfileVisibilityStatus visibilityStatus;

    /**
     * Manually managed optimistic concurrency revision.
     * This is deliberately not a Spring @Version property.
     */
    private long moderationRevision;

    private String lastModeratorId;

    private String lastReason;

    private Instant lastModeratedAt;

    public ProviderProfileModerationState() {
    }

    public String getProfileId() {
        return profileId;
    }

    public void setProfileId(String profileId) {
        this.profileId = profileId;
    }

    public ProviderProfileVisibilityStatus getVisibilityStatus() {
        return visibilityStatus;
    }

    public void setVisibilityStatus(
            ProviderProfileVisibilityStatus visibilityStatus
    ) {
        this.visibilityStatus = visibilityStatus;
    }

    public long getModerationRevision() {
        return moderationRevision;
    }

    public void setModerationRevision(long moderationRevision) {
        this.moderationRevision = moderationRevision;
    }

    public String getLastModeratorId() {
        return lastModeratorId;
    }

    public void setLastModeratorId(String lastModeratorId) {
        this.lastModeratorId = lastModeratorId;
    }

    public String getLastReason() {
        return lastReason;
    }

    public void setLastReason(String lastReason) {
        this.lastReason = lastReason;
    }

    public Instant getLastModeratedAt() {
        return lastModeratedAt;
    }

    public void setLastModeratedAt(Instant lastModeratedAt) {
        this.lastModeratedAt = lastModeratedAt;
    }
}
