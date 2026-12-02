package com.gamagerecruiters.marketplace.modules.messaging.service;

/**
 * Default no-op implementation used when AI-004 scoring is not wired or disabled.
 */
public class NoOpModerationService implements ModerationService {

    @Override
    public void scoreMessage(String messageId) {
        // Intentional no-op default so message sending works when AI-004 is absent.
    }
}
