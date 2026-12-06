package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;

/**
 * Messaging attachment storage port isolating Cloudinary upload/deletion failures from text chat.
 * Assets are stored as authenticated (private) delivery type; participants never receive raw
 * Cloudinary URLs — only short-lived signed URLs minted by {@link #signedUrl}.
 */
public interface MessagingStoragePort {

    boolean isAvailable();

    StoredChatImage store(String scopeId, byte[] content, ChatImageType type);

    /**
     * Returns a short-lived signed URL for a stored authenticated asset.
     *
     * @param publicId  Cloudinary public id of the asset
     * @param format    file format/extension (e.g. {@code jpg}, {@code png}, {@code webp})
     * @param expiresAt instant after which the signed URL must stop working
     */
    String signedUrl(String publicId, String format, Instant expiresAt);

    /**
     * Deletes a stored asset. Throws on failure so callers can persist a durable
     * cleanup record and retry later.
     */
    void delete(String publicId);

    /**
     * Best-effort deletion used only for orphaned uploads that were never persisted
     * to a message. Swallows failures because there is no durable record to retry.
     */
    void deleteBestEffort(String publicId);

    record StoredChatImage(String publicId, String url, String format) {
    }
}
