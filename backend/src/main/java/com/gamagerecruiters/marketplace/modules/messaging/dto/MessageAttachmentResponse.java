package com.gamagerecruiters.marketplace.modules.messaging.dto;

import java.util.regex.Pattern;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;

/**
 * Participant-safe attachment metadata exposed on chat messages and read-only moderation views.
 * {@code url} is the authenticated delivery endpoint path, never the raw Cloudinary URL.
 * {@code fileName} is masked if it contains phone numbers or email addresses.
 */
public record MessageAttachmentResponse(
        String id,
        String url,
        String fileName,
        String contentType,
        long sizeBytes
) {
    private static final Pattern PHONE_PATTERN = Pattern.compile("\\d{7,}");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("(?i)[\\w.+-]+@[\\w-]+\\.[\\w.-]+");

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
                maskFileName(attachment.getFileName(), attachment.getContentType()),
                attachment.getContentType(),
                attachment.getSizeBytes()
        );
    }

    private static String maskFileName(String fileName, String contentType) {
        if (fileName == null || fileName.isBlank()) {
            return fileName;
        }
        if (PHONE_PATTERN.matcher(fileName).find() || EMAIL_PATTERN.matcher(fileName).find()) {
            String format = deriveFormat(contentType, fileName);
            return "Image attachment." + format;
        }
        return fileName;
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
