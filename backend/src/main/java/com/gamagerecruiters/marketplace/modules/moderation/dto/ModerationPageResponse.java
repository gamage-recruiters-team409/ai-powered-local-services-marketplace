package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.util.List;

/** A page of moderation queue rows. Carries the effective AI thresholds (F8) so the queue classifies scores
 *  against the same configured policy as the backend. */
public record ModerationPageResponse(
        List<ModerationCaseResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        ModerationThresholdsView thresholds
) {
}
