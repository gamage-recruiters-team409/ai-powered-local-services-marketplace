package com.gamagerecruiters.marketplace.modules.ai.dto;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/**
 * Response payload for AI-assisted listing description generation (AI-003).
 */
public record AiListingDescriptionResponse(
        String description,
        Instant generatedAt,
        boolean cached,
        Integer remainingToday,
        boolean advisory,
        List<String> screeningIssues
) {

    public AiListingDescriptionResponse(
            String description,
            Instant generatedAt,
            boolean cached,
            Integer remainingToday,
            List<String> screeningIssues
    ) {
        this(
                description,
                generatedAt,
                cached,
                remainingToday,
                true,
                screeningIssues != null ? List.copyOf(screeningIssues) : Collections.emptyList()
        );
    }
}
