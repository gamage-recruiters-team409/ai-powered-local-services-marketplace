package com.gamagerecruiters.marketplace.modules.moderation.dto;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A signed-in user reports a piece of content (POST /api/v1/reports). The reporter never supplies the target (author)
 * id — it is resolved from the owning module — so it cannot be spoofed.
 *
 * @param contentType  the kind of content being reported
 * @param contentRef   the content's id within its owning module
 * @param reason       a short reason / category code (free text, validated for length)
 * @param reporterNote an optional free-text note from the reporter
 */
public record CreateReportRequest(
        @NotNull(message = "contentType is required")
        ContentType contentType,

        @NotBlank(message = "contentRef is required")
        @Size(max = 200, message = "contentRef must not exceed 200 characters")
        String contentRef,

        @NotBlank(message = "A reason is required")
        @Size(max = 100, message = "reason must not exceed 100 characters")
        String reason,

        @Size(max = 1000, message = "The note must not exceed 1000 characters")
        String reporterNote
) {
}
