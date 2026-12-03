package com.gamagerecruiters.marketplace.modules.messaging.dto;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;

/**
 * Public/participant-safe attachment metadata exposed on chat messages and read-only moderation views.
 */
public record MessageAttachmentResponse(
        String id,
        String url,
        String fileName,
        String contentType,
        long sizeBytes
) {
    public static MessageAttachmentResponse from(MessageAttachment attachment) {
        if (attachment == null) {
            return null;
        }
        return new MessageAttachmentResponse(
                attachment.getId(),
                attachment.getUrl(),
                attachment.getFileName(),
                attachment.getContentType(),
                attachment.getSizeBytes()
        );
    }
}
