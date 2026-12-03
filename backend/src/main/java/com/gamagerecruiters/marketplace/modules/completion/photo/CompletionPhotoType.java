package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.util.Optional;

/**
 * Accepted completion photo types, detected from the file content (magic bytes), never from the file name or the
 * Content-Type header the client sends.
 */
public enum CompletionPhotoType {
    JPEG("jpg"),
    PNG("png"),
    WEBP("webp");

    private final String format;

    CompletionPhotoType(String format) {
        this.format = format;
    }

    public String format() {
        return format;
    }

    public static Optional<CompletionPhotoType> detect(byte[] content) {
        if (content == null || content.length < 12) {
            return Optional.empty();
        }
        if ((content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8 && (content[2] & 0xFF) == 0xFF) {
            return Optional.of(JPEG);
        }
        if ((content[0] & 0xFF) == 0x89 && content[1] == 'P' && content[2] == 'N' && content[3] == 'G'
                && content[4] == 0x0D && content[5] == 0x0A && content[6] == 0x1A && content[7] == 0x0A) {
            return Optional.of(PNG);
        }
        if (content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F'
                && content[8] == 'W' && content[9] == 'E' && content[10] == 'B' && content[11] == 'P') {
            return Optional.of(WEBP);
        }
        return Optional.empty();
    }
}
