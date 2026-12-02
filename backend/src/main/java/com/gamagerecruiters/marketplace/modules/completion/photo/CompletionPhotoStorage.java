package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;

/** Where completion photos are kept (Cloudinary in the app; replaced in tests). */
public interface CompletionPhotoStorage {

    /** False when the storage is not configured (missing CLOUDINARY_* variables): uploads answer 503. */
    boolean isAvailable();

    /** Stores the photo privately under {@code completion/<bookingId>/} and returns its reference. */
    StoredPhoto store(String bookingId, byte[] content, CompletionPhotoType type);

    /** A link to a stored photo that stops working at {@code expiresAt}. */
    String signedUrl(String publicId, String format, Instant expiresAt);

    record StoredPhoto(String publicId, String format) {
    }
}
