package com.gamagerecruiters.marketplace.common.http;

import java.util.Objects;

import org.springframework.http.ContentDisposition;

public final class ContentDispositionHeaders {

    private static final int MAX_FILENAME_LENGTH = 255;

    private ContentDispositionHeaders() {}

    public static String attachment(String filename) {
        Objects.requireNonNull(filename, "filename");

        StringBuilder safeFilename = new StringBuilder(Math.min(filename.length(), MAX_FILENAME_LENGTH));
        for (int index = 0; index < filename.length() && safeFilename.length() < MAX_FILENAME_LENGTH; index++) {
            char character = filename.charAt(index);
            if (isAllowed(character)) {
                safeFilename.append(character);
            } else {
                safeFilename.append('_');
            }
        }
        if (safeFilename.chars().noneMatch(Character::isLetterOrDigit)) {
            throw new IllegalArgumentException("Attachment filename must contain an alphanumeric character.");
        }

        return ContentDisposition.attachment().filename(safeFilename.toString()).build().toString();
    }

    private static boolean isAllowed(char character) {
        return character >= 'A' && character <= 'Z'
                || character >= 'a' && character <= 'z'
                || character >= '0' && character <= '9'
                || character == '.'
                || character == '_'
                || character == '-';
    }
}
