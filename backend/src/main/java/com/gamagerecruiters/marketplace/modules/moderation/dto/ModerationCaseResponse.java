package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;

/** A moderation queue row (GET /moderation). */
public record ModerationCaseResponse(
        String id,
        ContentType contentType,
        String contentRef,
        ContentExcerpt content,
        String reporterId,
        FlagSource flagSource,
        String reason,
        Double aiScore,
        CaseStatus status,
        String decisionBy,
        Instant decisionAt,
        Instant createdAt
) {
}
