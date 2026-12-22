package com.gamagerecruiters.marketplace.modules.ai.credentials.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record SaveAiApiKeyRequest(
        @NotBlank(message = "API key is required")
        @Pattern(
                regexp = "^\\S{20,200}$",
                message = "API key format is invalid")
        String apiKey
) {
    public SaveAiApiKeyRequest {
        if (apiKey != null) {
            apiKey = apiKey.trim();
        }
    }
}
