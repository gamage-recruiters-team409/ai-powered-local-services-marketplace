package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One completion photo upload of a booking. Only the storage reference and metadata are kept (never the image or
 * the original file name).
 *
 * <p>{@code id} is the storage reference (Cloudinary public id {@code completion/<bookingId>/<uuid>}). It is chosen
 * before the photo is sent, so a partly finished upload can always be found and cleaned up. {@code uploadKey} is the
 * client's key for one selected file: a retry with the same key returns the same photo instead of uploading it
 * again (unique per booking and provider while set; removed when the upload is discarded).
 */
@Document(collection = "completion_photo_uploads")
public class CompletionPhotoUpload {

    @Id
    private String id;
    private String bookingId;
    private String providerId;
    private String uploadKey;
    private CompletionPhotoUploadStatus status;
    private String format;
    private long sizeBytes;
    private Instant createdAt;
    /** When the upload became READY. */
    private Instant uploadedAt;
    /** PENDING only: from this time the cleanup job may resolve the upload. */
    private Instant cleanupAfter;
    private int cleanupAttempts;
    /** PENDING only: when the cleanup job revoked the slot and deleted the asset once (a second delete follows). */
    private Instant revokedAt;
    private Instant updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getBookingId() {
        return bookingId;
    }

    public void setBookingId(String bookingId) {
        this.bookingId = bookingId;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public String getUploadKey() {
        return uploadKey;
    }

    public void setUploadKey(String uploadKey) {
        this.uploadKey = uploadKey;
    }

    public CompletionPhotoUploadStatus getStatus() {
        return status;
    }

    public void setStatus(CompletionPhotoUploadStatus status) {
        this.status = status;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public void setUploadedAt(Instant uploadedAt) {
        this.uploadedAt = uploadedAt;
    }

    public Instant getCleanupAfter() {
        return cleanupAfter;
    }

    public void setCleanupAfter(Instant cleanupAfter) {
        this.cleanupAfter = cleanupAfter;
    }

    public int getCleanupAttempts() {
        return cleanupAttempts;
    }

    public void setCleanupAttempts(int cleanupAttempts) {
        this.cleanupAttempts = cleanupAttempts;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
