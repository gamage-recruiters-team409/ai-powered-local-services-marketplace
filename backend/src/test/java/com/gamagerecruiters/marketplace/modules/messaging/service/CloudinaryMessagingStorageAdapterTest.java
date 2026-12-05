package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;

class CloudinaryMessagingStorageAdapterTest {

    private static Cloudinary configuredCloudinary(Uploader uploader) {
        Cloudinary cloudinary = new Cloudinary(Map.of(
                "cloud_name", "demo-cloud",
                "api_key", "demo-key",
                "api_secret", "demo-secret",
                "secure", "true"
        ));
        Cloudinary spy = org.mockito.Mockito.spy(cloudinary);
        when(spy.uploader()).thenReturn(uploader);
        return spy;
    }

    @Test
    void storeUploadsWithAuthenticatedDeliveryType() throws Exception {
        Uploader uploader = org.mockito.Mockito.mock(Uploader.class);
        when(uploader.upload(any(byte[].class), any())).thenReturn(Map.of(
                "public_id", "localserve/messaging/scope/id",
                "secure_url", "https://res.cloudinary.com/demo-cloud/image/authenticated/upload/localserve/messaging/scope/id.jpg"
        ));
        CloudinaryMessagingStorageAdapter adapter = new CloudinaryMessagingStorageAdapter(configuredCloudinary(uploader));

        MessagingStoragePort.StoredChatImage stored = adapter.store("scope", new byte[]{1, 2, 3}, ChatImageType.JPEG);

        assertThat(stored.publicId()).isEqualTo("localserve/messaging/scope/id");
        ArgumentCaptor<Map<?, ?>> optionsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(uploader).upload(any(byte[].class), optionsCaptor.capture());
        Map<?, ?> options = optionsCaptor.getValue();
        assertThat(options.get("resource_type")).isEqualTo("image");
        assertThat(options.get("type")).isEqualTo("authenticated");
        assertThat(options.get("asset_folder")).isEqualTo("localserve/messaging/scope");
        assertThat(options.get("format")).isEqualTo("jpg");
    }

    @Test
    void signedUrlUsesAuthenticatedDeliveryTypeAndExpiry() {
        CloudinaryMessagingStorageAdapter adapter = new CloudinaryMessagingStorageAdapter(new Cloudinary(Map.of(
                "cloud_name", "placeholder-cloud",
                "api_key", "placeholder-key",
                "api_secret", "placeholder-value"
        )));
        Instant expiresAt = Instant.parse("2026-12-10T10:05:00Z");

        String url = adapter.signedUrl("localserve/messaging/scope/id", "jpg", expiresAt);

        assertThat(url).contains("placeholder-cloud")
                .contains("download")
                .contains("expires_at=" + expiresAt.getEpochSecond())
                .contains("type=authenticated")
                .contains("signature=");
    }

    @Test
    void deleteAndDeleteBestEffortUseAuthenticatedDeliveryType() throws Exception {
        Uploader uploader = org.mockito.Mockito.mock(Uploader.class);
        when(uploader.destroy(any(String.class), any())).thenReturn(Map.of("result", "ok"));
        CloudinaryMessagingStorageAdapter adapter = new CloudinaryMessagingStorageAdapter(configuredCloudinary(uploader));

        adapter.delete("localserve/messaging/scope/id");
        adapter.deleteBestEffort("localserve/messaging/scope/id");

        ArgumentCaptor<Map<?, ?>> optionsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(uploader, org.mockito.Mockito.times(2)).destroy(eq("localserve/messaging/scope/id"), optionsCaptor.capture());
        assertThat(optionsCaptor.getAllValues()).allSatisfy(options -> {
            assertThat(options.get("resource_type")).isEqualTo("image");
            assertThat(options.get("type")).isEqualTo("authenticated");
            assertThat(options.get("invalidate")).isEqualTo(true);
        });
    }
}
