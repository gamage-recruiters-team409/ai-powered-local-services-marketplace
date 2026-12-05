package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.io.IOException;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;

/**
 * Validates chat attachment image size, declared MIME type compatibility, and actual file
 * magic bytes (JPEG, PNG, WEBP up to 5 MB by default). Callers must enforce participant
 * authorization and safety rate limits before invoking this validator.
 */
@Component
public class ChatAttachmentValidator {

    public static final long DEFAULT_MAX_FILE_BYTES = 5L * 1024L * 1024L;
    private static final int MAX_FILENAME_LENGTH = 120;

    private final long maxFileBytes;

    @Autowired
    public ChatAttachmentValidator(
            @Value("${app.messaging.attachments.max-bytes:" + DEFAULT_MAX_FILE_BYTES + "}") long maxFileBytes
    ) {
        if (maxFileBytes < 1L) {
            throw new IllegalArgumentException("app.messaging.attachments.max-bytes must be positive");
        }
        this.maxFileBytes = maxFileBytes;
    }

    public ValidatedChatImage validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ATTACHMENT_REQUIRED",
                    "Please select a JPEG, PNG, or WEBP image up to 5 MB.");
        }
        if (file.getSize() > maxFileBytes) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ATTACHMENT_TOO_LARGE",
                    "Chat image attachments must not exceed 5 MB.");
        }

        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ATTACHMENT",
                    "Unable to read uploaded image file.");
        }

        if (content == null || content.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ATTACHMENT_REQUIRED",
                    "Please select a non-empty JPEG, PNG, or WEBP image.");
        }
        if (content.length > maxFileBytes) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ATTACHMENT_TOO_LARGE",
                    "Chat image attachments must not exceed 5 MB.");
        }

        ChatImageType detected = ChatImageType.detect(content)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "UNSUPPORTED_ATTACHMENT_TYPE",
                        "Only JPEG, PNG, and WEBP image files are supported."
                ));

        if (!detected.matchesDeclaredMime(file.getContentType())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_ATTACHMENT_TYPE",
                    "Image file signature does not match its declared file type."
            );
        }

        String safeFileName = sanitizeFileName(file.getOriginalFilename(), detected.format());
        return new ValidatedChatImage(detected, content, safeFileName, content.length);
    }

    public static String sanitizeFileName(String originalName, String fallbackExt) {
        String ext = (fallbackExt == null || fallbackExt.isBlank()) ? "jpg" : fallbackExt.toLowerCase(Locale.ROOT);
        if (originalName == null || originalName.isBlank()) {
            return "chat-image." + ext;
        }
        String normalizedPath = originalName.trim().replace('\\', '/');
        int lastSlash = normalizedPath.lastIndexOf('/');
        String leaf = lastSlash >= 0 ? normalizedPath.substring(lastSlash + 1) : normalizedPath;
        String cleaned = leaf
                .replaceAll("[^A-Za-z0-9._ -]", "")
                .replaceAll("\\s+", " ")
                .trim()
                .replaceAll("^[._ ]+", "");
        if (cleaned.length() > MAX_FILENAME_LENGTH) {
            cleaned = cleaned.substring(0, MAX_FILENAME_LENGTH).trim();
        }
        if (cleaned.isEmpty() || !cleaned.matches(".*[A-Za-z0-9].*")) {
            return "chat-image." + ext;
        }
        return cleaned;
    }

    public record ValidatedChatImage(
            ChatImageType type,
            byte[] content,
            String fileName,
            long sizeBytes
    ) {
    }
}
