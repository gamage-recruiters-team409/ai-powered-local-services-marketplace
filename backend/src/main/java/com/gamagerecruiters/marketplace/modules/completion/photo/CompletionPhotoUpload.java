package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A photo the provider uploaded for a booking. Only its storage reference and metadata are kept (never the image or
 * the original file name). Mark-completed accepts only references recorded here for the same booking and provider.
 */
@Document(collection = "completion_photo_uploads")
public class CompletionPhotoUpload {

    /** The storage reference (public id), e.g. {@code completion/<bookingId>/<uuid>}. */
    @Id
    private String id;
    private String bookingId;
    private String providerId;
    private String format;
    private long sizeBytes;
    private Instant uploadedAt;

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

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public void setUploadedAt(Instant uploadedAt) {
        this.uploadedAt = uploadedAt;
    }
}
