package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;

/** Where completion photos are kept (Cloudinary in the app; replaced in tests). */
public interface CompletionPhotoStorage {

    /** False when the storage is not configured (missing CLOUDINARY_* variables): uploads answer 503. */
    boolean isAvailable();

    /**
     * Stores the photo privately under the given reference ({@code completion/<bookingId>/<uuid>}), never
     * overwriting an existing asset. Throws when the outcome is unknown or failed; the caller then deletes the
     * reference (or leaves it to the cleanup job) because the asset may still have been created.
     */
    StoredPhoto store(String publicId, byte[] content, CompletionPhotoType type);

    /** Deletes the asset. Succeeds when it is deleted or does not exist; throws when that cannot be confirmed. */
    void delete(String publicId);

    /** A link to a stored photo that stops working at {@code expiresAt}. */
    String signedUrl(String publicId, String format, Instant expiresAt);

    record StoredPhoto(String publicId, String format) {
    }
}
