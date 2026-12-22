package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.time.Instant;

/**
 * Short-lived signed delivery URL for a private chat image attachment.
 * Returned only after participant or authorised moderator/mediator checks pass.
 */
public record MessageAttachmentDeliveryResponse(
        String url,
        Instant expiresAt,
        String contentType,
        String fileName
) {
}
