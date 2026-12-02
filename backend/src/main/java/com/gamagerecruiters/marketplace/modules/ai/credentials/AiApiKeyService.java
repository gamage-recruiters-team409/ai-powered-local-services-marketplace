package com.gamagerecruiters.marketplace.modules.ai.credentials;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyPort.StoredAiApiKey;
import com.gamagerecruiters.marketplace.modules.ai.credentials.dto.AiApiKeyStatusResponse;

@Service
public class AiApiKeyService {

    private static final Logger log = LoggerFactory.getLogger(AiApiKeyService.class);
    private static final int HINT_SUFFIX_LENGTH = 4;

    private final AiApiKeyPort port;
    private final AiApiKeyCipher cipher;

    public AiApiKeyService(AiApiKeyPort port, AiApiKeyCipher cipher) {
        this.port = port;
        this.cipher = cipher;
    }

    public AiApiKeyStatusResponse status(String userId) {
        StoredAiApiKey stored = port.find(userId);
        if (stored == null || stored.ciphertext() == null || stored.ciphertext().isBlank()) {
            return AiApiKeyStatusResponse.notConfigured();
        }
        String decrypted = cipher.decrypt(stored.ciphertext());
        boolean decryptable = decrypted != null && !decrypted.isBlank();
        return new AiApiKeyStatusResponse(true, stored.hint(), stored.updatedAt(), decryptable);
    }

    public AiApiKeyStatusResponse save(String userId, String apiKey) {
        String normalized = apiKey == null ? "" : apiKey.trim();
        if (normalized.length() < 20 || normalized.length() > 200) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AI_API_KEY",
                    "API key format is invalid");
        }
        Instant now = Instant.now();
        String hint = "****" + normalized.substring(normalized.length() - HINT_SUFFIX_LENGTH);
        port.save(userId, cipher.encrypt(normalized), hint, now);
        return new AiApiKeyStatusResponse(true, hint, now);
    }

    public void clear(String userId) {
        port.clear(userId);
    }

    public String resolveApiKey(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        StoredAiApiKey stored = port.find(userId);
        if (stored == null || stored.ciphertext() == null || stored.ciphertext().isBlank()) {
            return null;
        }
        String decrypted = cipher.decrypt(stored.ciphertext());
        if (decrypted == null || decrypted.isBlank()) {
            log.warn("Stored AI API key could not be decrypted userId={}", userId);
            return null;
        }
        return decrypted;
    }
}
