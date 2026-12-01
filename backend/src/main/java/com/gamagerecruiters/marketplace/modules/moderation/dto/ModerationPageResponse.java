package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.util.List;

/** A page of moderation queue rows. */
public record ModerationPageResponse(
        List<ModerationCaseResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
}
