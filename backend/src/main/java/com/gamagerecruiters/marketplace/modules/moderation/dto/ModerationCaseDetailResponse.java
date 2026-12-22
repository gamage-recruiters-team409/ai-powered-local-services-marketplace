package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;

/**
 * Full case view (GET /moderation/{id}): the reported content excerpt with highlighted signals, the AI assistance
 * panel, the report details, and a count of the target's previous upheld (HIDDEN) infractions.
 */
public record ModerationCaseDetailResponse(
        String id,
        ContentType contentType,
        String contentRef,
        String targetId,
        ContentExcerpt content,
        AiAssistanceView aiAssistance,
        String reporterId,
        FlagSource flagSource,
        String reason,
        String reporterNote,
        CaseStatus status,
        String decisionBy,
        Instant decisionAt,
        String decisionNote,
        long previousInfractions,
        Instant createdAt
) {
}
