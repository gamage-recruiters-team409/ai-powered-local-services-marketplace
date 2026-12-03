package com.gamagerecruiters.marketplace.modules.ai.dto;

import java.time.Instant;

public record AiDisputeSummaryResponse(
        String disputeId,
        String summary,
        Instant generatedAt,
        boolean cached,
        boolean advisory,
        Integer remainingToday
) {
    public AiDisputeSummaryResponse(
            String disputeId,
            String summary,
            Instant generatedAt,
            boolean cached,
            Integer remainingToday
    ) {
        this(disputeId, summary, generatedAt, cached, true, remainingToday);
    }
}
