package com.gamagerecruiters.marketplace.modules.ai.credentials.dto;

import java.time.Instant;

public record AiApiKeyStatusResponse(
        boolean configured,
        String hint,
        Instant updatedAt
) {
    public static AiApiKeyStatusResponse notConfigured() {
        return new AiApiKeyStatusResponse(false, null, null);
    }
}
