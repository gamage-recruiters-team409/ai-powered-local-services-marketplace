package com.gamagerecruiters.marketplace.modules.ai.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

class AiApiKeyCipherTest {

    @Test
    void encryptsAndDecryptsRoundTrip() {
        AiApiKeyCipher cipher = new AiApiKeyCipher("unit-test-encryption-secret", "");

        String encrypted = cipher.encrypt("AIzaExampleKey_1234567890");

        assertThat(encrypted).doesNotContain("AIzaExampleKey");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("AIzaExampleKey_1234567890");
    }

    @Test
    void wrongSecretCannotDecrypt() {
        AiApiKeyCipher cipher = new AiApiKeyCipher("unit-test-encryption-secret", "");
        AiApiKeyCipher other = new AiApiKeyCipher("different-encryption-secret", "");

        assertThat(other.decrypt(cipher.encrypt("AIzaExampleKey_1234567890"))).isNull();
    }

    @Test
    void fallsBackToJwtSecret() {
        AiApiKeyCipher cipher = new AiApiKeyCipher("", "jwt-fallback-secret");

        assertThat(cipher.decrypt(cipher.encrypt("AIzaExampleKey_1234567890")))
                .isEqualTo("AIzaExampleKey_1234567890");
    }

    @Test
    void missingSecretReportsStorageUnavailableWithoutLeakingDetails() {
        AiApiKeyCipher cipher = new AiApiKeyCipher("", "");

        assertThatThrownBy(() -> cipher.encrypt("AIzaExampleKey_1234567890"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not configured");
    }

    @Test
    void decryptsWithPreviousSecretDuringRotation() {
        AiApiKeyCipher oldCipher = new AiApiKeyCipher("old-encryption-secret", "");
        String ciphertext = oldCipher.encrypt("AIzaExampleKey_1234567890");

        AiApiKeyCipher rotatedCipher = new AiApiKeyCipher(
                "new-encryption-secret", "", "other-secret,old-encryption-secret");

        assertThat(rotatedCipher.decrypt(ciphertext)).isEqualTo("AIzaExampleKey_1234567890");
    }
}
