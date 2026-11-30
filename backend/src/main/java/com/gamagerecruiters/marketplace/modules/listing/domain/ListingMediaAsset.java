package com.gamagerecruiters.marketplace.modules.listing.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Persistent lifecycle record for application-managed Cloudinary listing portfolio assets
 * ({@code localserve/service-listings/{providerId}/{assetId}}).
 *
 * <p>Keyed by canonical lowercase {@code publicId} ({@code _id}) so deletion and in-progress
 * destruction states survive application restarts, capacity growth, and time without relying
 * solely on temporary in-memory tombstones.
 */
@Document(collection = "listing_media_assets")
public class ListingMediaAsset {

    @Id
    private String canonicalPublicId;

    private String publicId;

    private String providerId;

    private ListingMediaAssetStatus status;

    private Instant createdAt;

    private Instant updatedAt;

    private Instant deletedAt;

    @Version
    private Long version;

    public ListingMediaAsset() {
    }

    public ListingMediaAsset(
            String canonicalPublicId,
            String publicId,
            String providerId,
            ListingMediaAssetStatus status,
            Instant createdAt,
            Instant updatedAt,
            Instant deletedAt
    ) {
        this.canonicalPublicId = canonicalPublicId;
        this.publicId = publicId;
        this.providerId = providerId;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.deletedAt = deletedAt;
    }

    public String getCanonicalPublicId() {
        return canonicalPublicId;
    }

    public void setCanonicalPublicId(String canonicalPublicId) {
        this.canonicalPublicId = canonicalPublicId;
    }

    public String getPublicId() {
        return publicId;
    }

    public void setPublicId(String publicId) {
        this.publicId = publicId;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public ListingMediaAssetStatus getStatus() {
        return status;
    }

    public void setStatus(ListingMediaAssetStatus status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
