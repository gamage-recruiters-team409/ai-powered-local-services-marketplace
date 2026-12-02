package com.gamagerecruiters.marketplace.modules.ai.credentials.dto;

import java.time.Instant;

public record AiApiKeyStatusResponse(
        boolean configured,
        String hint,
        Instant updatedAt,
        boolean decryptable
) {
    public AiApiKeyStatusResponse(boolean configured, String hint, Instant updatedAt) {
        this(configured, hint, updatedAt, configured);
    }

    public static AiApiKeyStatusResponse notConfigured() {
        return new AiApiKeyStatusResponse(false, null, null, false);
    }
}
