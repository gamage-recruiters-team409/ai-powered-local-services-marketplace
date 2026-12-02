package com.gamagerecruiters.marketplace.modules.ai.credentials;

import java.time.Instant;

public interface AiApiKeyPort {

    record StoredAiApiKey(String ciphertext, String hint, Instant updatedAt) {
    }

    StoredAiApiKey find(String userId);

    void save(String userId, String ciphertext, String hint, Instant updatedAt);

    void clear(String userId);
}
