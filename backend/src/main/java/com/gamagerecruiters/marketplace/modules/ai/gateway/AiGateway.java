package com.gamagerecruiters.marketplace.modules.ai.gateway;

public interface AiGateway {

    AiGenerationResult generate(AiGenerationRequest request);

    default AiGenerationResult generate(AiGenerationRequest request, String apiKeyOverride) {
        return generate(request);
    }

    default AiGenerationResult generate(AiGenerationRequest request, String apiKeyOverride, long timeoutMs) {
        return generate(request, apiKeyOverride);
    }
}
