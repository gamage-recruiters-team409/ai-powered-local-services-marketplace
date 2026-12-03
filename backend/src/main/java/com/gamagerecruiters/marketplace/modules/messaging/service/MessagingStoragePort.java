package com.gamagerecruiters.marketplace.modules.messaging.service;

import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;

/**
 * Messaging attachment storage port isolating Cloudinary upload/deletion failures from text chat.
 */
public interface MessagingStoragePort {

    boolean isAvailable();

    StoredChatImage store(String scopeId, byte[] content, ChatImageType type);

    void deleteBestEffort(String publicId);

    record StoredChatImage(String publicId, String url, String format) {
    }
}
