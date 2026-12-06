package com.gamagerecruiters.marketplace.modules.messaging.dto;


import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;

/**
 * Participant-safe attachment metadata exposed on chat messages and read-only moderation views.
 * {@code url} is the authenticated delivery endpoint path, never the raw Cloudinary URL.
 * {@code fileName} is always a neutral server-generated name, including for historical attachments.
 */
public record MessageAttachmentResponse(
        String id,
        String url,
        String fileName,
        String contentType,
        long sizeBytes
) {

    public static MessageAttachmentResponse from(MessageAttachment attachment, String messageId) {
        if (attachment == null) {
            return null;
        }
        String deliveryPath = messageId != null && attachment.getId() != null
                ? "/api/v1/messages/" + messageId + "/attachments/" + attachment.getId()
                : null;
        return new MessageAttachmentResponse(
                attachment.getId(),
                deliveryPath,
                neutralFileName(attachment.getContentType()),
                attachment.getContentType(),
                attachment.getSizeBytes()
        );
    }

    private static String neutralFileName(String contentType) {
        return "Image attachment." + deriveFormat(contentType, null);
    }

    private static String deriveFormat(String contentType, String fileName) {
        if (contentType != null) {
            if (contentType.contains("png")) return "png";
            if (contentType.contains("webp")) return "webp";
            if (contentType.contains("gif")) return "gif";
            if (contentType.contains("jpeg") || contentType.contains("jpg")) return "jpg";
        }
        if (fileName != null) {
            int dot = fileName.lastIndexOf('.');
            if (dot > 0 && dot < fileName.length() - 1) {
                return fileName.substring(dot + 1).toLowerCase();
            }
        }
        return "jpg";
    }
}
