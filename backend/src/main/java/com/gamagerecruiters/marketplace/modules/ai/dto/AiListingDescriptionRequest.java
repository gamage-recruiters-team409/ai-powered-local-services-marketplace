package com.gamagerecruiters.marketplace.modules.ai.dto;

import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request payload for AI-assisted listing description generation (AI-003).
 */
public record AiListingDescriptionRequest(
        @NotBlank(message = "Title is required")
        @Size(max = 120, message = "Title must not exceed 120 characters")
        @Pattern(regexp = "^[^\\p{Cntrl}]+$", message = "Title must not contain control characters")
        String title,

        @Size(max = 100, message = "Category name must not exceed 100 characters")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Category name must not contain control characters")
        String categoryName,

        @Size(max = 500, message = "Key points must not exceed 500 characters")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Key points must not contain control characters")
        String keyPoints,

        @Size(max = 3000, message = "Existing description must not exceed 3000 characters")
        @Pattern(regexp = "^[^\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]*$", message = "Existing description must not contain control characters")
        String existingDescription,

        AiTone tone,

        AiLength length,

        boolean regenerate
) {

    public AiListingDescriptionRequest {
        title = strip(title);
        categoryName = strip(categoryName);
        keyPoints = strip(keyPoints);
        existingDescription = strip(existingDescription);
        if (tone == null) {
            tone = AiTone.PROFESSIONAL;
        }
        if (length == null) {
            length = AiLength.MEDIUM;
        }
    }
        private static String strip(String value) {
        if (value == null) {
            return null;
        }
        int start = 0;
        int end = value.length();
        while (start < end
                && (Character.isWhitespace(value.charAt(start)) || Character.isSpaceChar(value.charAt(start)))) {
            start++;
        }
        while (end > start
                && (Character.isWhitespace(value.charAt(end - 1)) || Character.isSpaceChar(value.charAt(end - 1)))) {
            end--;
        }
        return value.substring(start, end);
    }
}
