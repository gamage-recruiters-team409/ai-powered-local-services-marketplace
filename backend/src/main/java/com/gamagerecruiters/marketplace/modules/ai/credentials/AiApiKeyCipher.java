package com.gamagerecruiters.marketplace.modules.ai.credentials;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

@Component
public class AiApiKeyCipher {

    private static final Logger log = LoggerFactory.getLogger(AiApiKeyCipher.class);
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String secret;
    private final List<String> previousSecrets;

    public AiApiKeyCipher(
            @Value("${app.ai.user-key.encryption-secret:}") String secret,
            @Value("${app.jwt.secret:}") String fallbackSecret
    ) {
        this(secret, fallbackSecret, "");
    }

    @Autowired
    public AiApiKeyCipher(
            @Value("${app.ai.user-key.encryption-secret:}") String secret,
            @Value("${app.jwt.secret:}") String fallbackSecret,
            @Value("${app.ai.user-key.previous-encryption-secrets:}") String previousSecretsRaw
    ) {
        if (isBlank(secret) && !isBlank(fallbackSecret)) {
            log.warn("AI_USER_KEY_ENCRYPTION_SECRET is not configured; falling back to JWT secret. "
                    + "Configure a dedicated AI_USER_KEY_ENCRYPTION_SECRET in production.");
        }
        this.secret = !isBlank(secret) ? secret : fallbackSecret;
        this.previousSecrets = parsePreviousSecrets(previousSecretsRaw);
    }

    public String encrypt(String plaintext) {
        if (isBlank(plaintext)) {
            throw storageUnavailable();
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(payload);
        } catch (GeneralSecurityException failure) {
            throw storageUnavailable();
        }
    }

    public String decrypt(String encoded) {
        if (isBlank(encoded)) {
            return null;
        }
        byte[] payload;
        try {
            payload = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException failure) {
            return null;
        }
        if (payload.length <= IV_LENGTH) {
            return null;
        }
        String primary = decryptWithSecret(payload, secret);
        if (primary != null) {
            return primary;
        }
        for (String previousSecret : previousSecrets) {
            String rotated = decryptWithSecret(payload, previousSecret);
            if (rotated != null) {
                return rotated;
            }
        }
        return null;
    }

    private String decryptWithSecret(byte[] payload, String candidateSecret) {
        if (isBlank(candidateSecret)) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(payload, 0, iv, 0, IV_LENGTH);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keyFor(candidateSecret), new GCMParameterSpec(TAG_BITS, iv));
            byte[] decrypted = cipher.doFinal(payload, IV_LENGTH, payload.length - IV_LENGTH);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException failure) {
            return null;
        }
    }

    private SecretKeySpec key() throws GeneralSecurityException {
        return keyFor(secret);
    }

    private SecretKeySpec keyFor(String candidateSecret) throws GeneralSecurityException {
        if (isBlank(candidateSecret)) {
            throw storageUnavailable();
        }
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(candidateSecret.getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(digest, "AES");
    }

    private static List<String> parsePreviousSecrets(String raw) {
        if (isBlank(raw)) {
            return List.of();
        }
        List<String> parsed = new ArrayList<>();
        for (String part : raw.split(",")) {
            if (!isBlank(part)) {
                parsed.add(part.trim());
            }
        }
        return List.copyOf(parsed);
    }

    private ApiException storageUnavailable() {
        return new ApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "AI_KEY_STORAGE_UNAVAILABLE",
                "AI key storage is not configured");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
