package com.gamagerecruiters.marketplace.modules.messaging.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * Supported chat attachment image formats verified by file signature (magic bytes).
 */
public enum ChatImageType {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    WEBP("image/webp", "webp");

    private final String mimeType;
    private final String format;

    ChatImageType(String mimeType, String format) {
        this.mimeType = mimeType;
        this.format = format;
    }

    public String mimeType() {
        return mimeType;
    }

    public String format() {
        return format;
    }

    public boolean matchesDeclaredMime(String declaredContentType) {
        if (declaredContentType == null || declaredContentType.isBlank()) {
            return true;
        }
        String normalized = declaredContentType.trim().toLowerCase(Locale.ROOT);
        int paramIdx = normalized.indexOf(';');
        if (paramIdx >= 0) {
            normalized = normalized.substring(0, paramIdx).trim();
        }
        if ("application/octet-stream".equals(normalized)) {
            return true;
        }
        if (this == JPEG && "image/jpg".equals(normalized)) {
            return true;
        }
        return mimeType.equals(normalized);
    }

    /**
     * Detects image format solely from actual file magic bytes.
     */
    public static Optional<ChatImageType> detect(byte[] bytes) {
        if (bytes == null || bytes.length < 3) {
            return Optional.empty();
        }
        if (isJpegSignature(bytes)) {
            return Optional.of(JPEG);
        }
        if (isPngSignature(bytes)) {
            return Optional.of(PNG);
        }
        if (isWebpSignature(bytes)) {
            return Optional.of(WEBP);
        }
        return Optional.empty();
    }

    private static boolean isJpegSignature(byte[] bytes) {
        return bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF;
    }

    private static boolean isPngSignature(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && (bytes[1] & 0xFF) == 0x50
                && (bytes[2] & 0xFF) == 0x4E
                && (bytes[3] & 0xFF) == 0x47
                && (bytes[4] & 0xFF) == 0x0D
                && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A
                && (bytes[7] & 0xFF) == 0x0A;
    }

    private static boolean isWebpSignature(byte[] bytes) {
        return bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }
}
