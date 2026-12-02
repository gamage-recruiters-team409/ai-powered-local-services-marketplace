package com.gamagerecruiters.marketplace.modules.messaging.service;

/**
 * Advisory AI-004 moderation port called asynchronously after a message is saved and committed.
 * Implementations may only inspect the message and call {@link MessageService#flagMessage} —
 * never hide or delete messages.
 */
public interface ModerationService {

    void scoreMessage(String messageId);
}
