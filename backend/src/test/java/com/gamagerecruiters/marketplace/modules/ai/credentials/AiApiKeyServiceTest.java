package com.gamagerecruiters.marketplace.modules.ai.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyPort.StoredAiApiKey;

@ExtendWith(MockitoExtension.class)
class AiApiKeyServiceTest {

    private static final String USER_ID = "user-1";
    private static final String API_KEY = "AIzaExampleKey_1234567890";

    @Mock
    private AiApiKeyPort port;

    private final AiApiKeyCipher cipher = new AiApiKeyCipher("unit-test-encryption-secret", "");

    @Test
    void saveEncryptsKeyAndStoresOnlyHint() {
        AiApiKeyService service = new AiApiKeyService(port, cipher);

        var status = service.save(USER_ID, API_KEY);

        ArgumentCaptor<String> ciphertext = ArgumentCaptor.forClass(String.class);
        verify(port).save(eq(USER_ID), ciphertext.capture(), eq("****7890"), any(Instant.class));
        assertThat(ciphertext.getValue()).doesNotContain(API_KEY);
        assertThat(status.configured()).isTrue();
        assertThat(status.hint()).isEqualTo("****7890");
    }

    @Test
    void statusAndResolveReadStoredKey() {
        String encrypted = cipher.encrypt(API_KEY);
        when(port.find(USER_ID)).thenReturn(new StoredAiApiKey(encrypted, "****7890", Instant.now()));
        AiApiKeyService service = new AiApiKeyService(port, cipher);

        assertThat(service.status(USER_ID).configured()).isTrue();
        assertThat(service.status(USER_ID).decryptable()).isTrue();
        assertThat(service.resolveApiKey(USER_ID)).isEqualTo(API_KEY);
    }

    @Test
    void undecryptableStoredKeyReportsConfiguredTrueAndDecryptableFalse() {
        AiApiKeyCipher oldCipher = new AiApiKeyCipher("old-secret-before-rotation", "");
        String encryptedWithOld = oldCipher.encrypt(API_KEY);
        when(port.find(USER_ID)).thenReturn(new StoredAiApiKey(encryptedWithOld, "****7890", Instant.now()));
        AiApiKeyService service = new AiApiKeyService(port, cipher);

        var status = service.status(USER_ID);
        assertThat(status.configured()).isTrue();
        assertThat(status.decryptable()).isFalse();
        assertThat(service.resolveApiKey(USER_ID)).isNull();
    }

    @Test
    void blankUserIdOrMissingKeyResolvesToNull() {
        AiApiKeyService service = new AiApiKeyService(port, cipher);

        assertThat(service.resolveApiKey(null)).isNull();
        assertThat(service.resolveApiKey(USER_ID)).isNull();
        assertThat(service.status(USER_ID).configured()).isFalse();
    }

    @Test
    void clearDelegatesToPort() {
        AiApiKeyService service = new AiApiKeyService(port, cipher);

        service.clear(USER_ID);

        verify(port).clear(USER_ID);
    }
}
