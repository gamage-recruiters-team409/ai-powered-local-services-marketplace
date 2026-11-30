package com.gamagerecruiters.marketplace.modules.listing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse;

class CloudinaryListingMediaStorageServiceTest {

    private Cloudinary configuredCloudinary(Uploader uploader) {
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
    @DisplayName("SR-01: uploads valid image using full folder-scoped public_id without duplicate folder key")
    void uploadsValidImageSuccessfully() throws IOException {
        Uploader uploader = mock(Uploader.class);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Map<String, Object>> optionsCaptor = org.mockito.ArgumentCaptor.forClass(Map.class);
        when(uploader.upload(any(byte[].class), anyMap())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> opts = inv.getArgument(1);
            String requestedPublicId = String.valueOf(opts.get("public_id"));
            return Map.of(
                    "public_id", requestedPublicId,
                    "secure_url", "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + requestedPublicId + ".webp"
            );
        });

        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        byte[] validWebp = new byte[]{
                'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 0x56, 0x50, 0x38, 0x20
        };
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "../../<script>ac-wash\r\nphoto.webp",
                "image/webp",
                validWebp
        );

        ListingMediaUploadResponse response = service.uploadPortfolioImage("prov-1", file);
        verify(uploader).upload(any(byte[].class), optionsCaptor.capture());
        Map<String, Object> sentOptions = optionsCaptor.getValue();
        assertThat(sentOptions).doesNotContainKey("folder");
        assertThat(sentOptions.get("asset_folder")).isEqualTo("localserve/service-listings/prov-1");
        assertThat(String.valueOf(sentOptions.get("public_id"))).startsWith("localserve/service-listings/prov-1/");
        assertThat(sentOptions.get("use_filename")).isEqualTo(false);
        assertThat(sentOptions.get("unique_filename")).isEqualTo(false);

        assertThat(response.publicId()).startsWith("localserve/service-listings/prov-1/");
        assertThat(response.secureUrl()).endsWith(".webp");
        assertThat(response.fileName()).isEqualTo("scriptac-washphoto.webp");
        assertThat(response.contentType()).isEqualTo("image/webp");
        assertThat(response.sizeBytes()).isEqualTo(validWebp.length);

        ListingMediaValidator validator = new ListingMediaValidator();
        assertThat(validator.validate(java.util.List.of(response.secureUrl()), response.secureUrl(), true).images())
                .containsExactly(response.secureUrl());
    }

    @Test
    @DisplayName("SR-01/SR-02/SR-06: maps Cloudinary SDK RuntimeException and unprefixed public_id to 502 and avoids folder collisions")
    void mapsSdkRuntimeExceptionToBadGatewayAndPreventsProviderPrefixCollisions() throws IOException {
        Uploader uploader = mock(Uploader.class);
        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        byte[] validJpegHeader = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        MockMultipartFile truncatedJpeg = new MockMultipartFile("file", "bad.jpg", "image/jpeg", validJpegHeader);

        when(uploader.upload(any(byte[].class), anyMap()))
                .thenThrow(new RuntimeException("Cloudinary HTTP 400: Invalid image file"));
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", truncatedJpeg))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_UPLOAD_FAILED");
                });

        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "bare-uuid-without-folder",
                "secure_url", "https://res.cloudinary.com/demo-cloud/image/upload/v1/bare-uuid-without-folder.jpg"
        ));
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", truncatedJpeg))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_UPLOAD_FAILED");
                });

        // SR-06: provider IDs differing in punctuation must not collide into the same folder prefix
        assertThatThrownBy(() -> service.deletePortfolioImageByPublicId(
                "prov.1", "localserve/service-listings/prov_1/img-123"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });
    }

    @Test
    @DisplayName("Rejects empty file, unsupported MIME format, and files exceeding 5 MB with 400 ApiException")
    void rejectsInvalidFiles() {
        Uploader uploader = mock(Uploader.class);
        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        MockMultipartFile empty = new MockMultipartFile("file", "empty.jpg", "image/jpeg", new byte[0]);
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", empty))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("INVALID_MEDIA_FILE");
                });

        MockMultipartFile pdfFile = new MockMultipartFile("file", "quote.pdf", "application/pdf", new byte[]{1, 2});
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", pdfFile))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("UNSUPPORTED_IMAGE_FORMAT");
                });

        byte[] oversized = new byte[(int) CloudinaryListingMediaStorageService.MAX_FILE_SIZE_BYTES + 1];
        MockMultipartFile bigFile = new MockMultipartFile("file", "huge.png", "image/png", oversized);
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", bigFile))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("FILE_TOO_LARGE");
                });
    }

    @Test
    @DisplayName("CR-3: rejects spoofed Content-Type payloads whose magic bytes do not match JPEG, PNG, or WEBP")
    void rejectsSpoofedImageSignatures() throws IOException {
        Uploader uploader = mock(Uploader.class);
        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        MockMultipartFile spoofedJpeg = new MockMultipartFile(
                "file", "evil.jpg", "image/jpeg", "<html><script>alert(1)</script></html>".getBytes());
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", spoofedJpeg))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("INVALID_FILE_SIGNATURE");
                });

        MockMultipartFile spoofedPng = new MockMultipartFile(
                "file", "fake.png", "image/png", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", spoofedPng))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("INVALID_FILE_SIGNATURE");
                });

        MockMultipartFile spoofedWebp = new MockMultipartFile(
                "file", "fake.webp", "image/webp", new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'A', 'V', 'I', ' '});
        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", spoofedWebp))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("INVALID_FILE_SIGNATURE");
                });

        verify(uploader, never()).upload(any(byte[].class), anyMap());
    }

    @Test
    @DisplayName("Fails gracefully with 503 MEDIA_STORAGE_NOT_CONFIGURED when Cloudinary credentials are empty")
    void failsGracefullyWhenUnconfigured() {
        Cloudinary unconfigured = new Cloudinary(Map.of(
                "cloud_name", "",
                "api_key", "",
                "api_secret", ""
        ));
        CloudinaryListingMediaStorageService service = new CloudinaryListingMediaStorageService(unconfigured);
        MockMultipartFile file = new MockMultipartFile(
                "file", "work.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0});

        assertThatThrownBy(() -> service.uploadPortfolioImage("prov-1", file))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_STORAGE_NOT_CONFIGURED");
                });
    }

    @Test
    @DisplayName("Destroys provider-owned Cloudinary publicId with invalidate=true and blocks cross-provider IDOR or traversal")
    void deletesOwnedPublicIdAndBlocksIdorOrTraversal() throws IOException {
        Uploader uploader = mock(Uploader.class);
        when(uploader.destroy(eq("localserve/service-listings/prov-1/img-123"), anyMap()))
                .thenReturn(Map.of("result", "ok"));

        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        service.deletePortfolioImageByPublicId("prov-1", "localserve/service-listings/prov-1/img-123");
        verify(uploader).destroy(eq("localserve/service-listings/prov-1/img-123"), anyMap());

        assertThatThrownBy(() -> service.deletePortfolioImageByPublicId(
                "prov-1", "localserve/service-listings/prov-2/img-999"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });

        assertThatThrownBy(() -> service.deletePortfolioImageByPublicId(
                "prov-1", "localserve/service-listings/prov-1/../prov-2/img-999"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("INVALID_MEDIA_PUBLIC_ID");
                });
    }

    @Test
    @DisplayName("Best-effort URL cleanup destroys matching owned Cloudinary asset and safely ignores external or foreign URLs")
    void bestEffortUrlCleanupRespectsCloudOwnershipAndNeverThrows() throws IOException {
        Uploader uploader = mock(Uploader.class);
        when(uploader.destroy(eq("localserve/service-listings/prov-1/abc-1"), anyMap()))
                .thenReturn(Map.of("result", "ok"));

        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        boolean cleaned = service.deletePortfolioImageByUrlBestEffort(
                "prov-1",
                "https://res.cloudinary.com/demo-cloud/image/upload/v1795543170/localserve/service-listings/prov-1/abc-1.png"
        );
        assertThat(cleaned).isTrue();
        verify(uploader).destroy(eq("localserve/service-listings/prov-1/abc-1"), anyMap());

        assertThat(service.deletePortfolioImageByUrlBestEffort(
                "prov-1", "https://cdn.example.com/external-photo.jpg")).isFalse();
        assertThat(service.deletePortfolioImageByUrlBestEffort(
                "prov-1", "https://res.cloudinary.com/other-cloud/image/upload/v1/localserve/service-listings/prov-1/abc-2.jpg")).isFalse();
        assertThat(service.deletePortfolioImageByUrlBestEffort(
                "prov-1", "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov-2/abc-3.jpg")).isFalse();
        verify(uploader, never()).destroy(eq("localserve/service-listings/prov-2/abc-3"), anyMap());

        when(uploader.destroy(eq("localserve/service-listings/prov-1/err-1"), anyMap()))
                .thenThrow(new IOException("Transient network error"));
        assertThat(service.deletePortfolioImageByUrlBestEffort(
                "prov-1",
                "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov-1/err-1.webp"
        )).isFalse();
    }

    @Test
    @DisplayName("F1: enforces managed Cloudinary asset ownership across transforms/encoding/traversal while preserving external HTTPS URLs")
    void enforcesManagedAssetOwnershipAndPreservesExternalHttpsUrls() {
        Uploader uploader = mock(Uploader.class);
        CloudinaryListingMediaStorageService service =
                new CloudinaryListingMediaStorageService(configuredCloudinary(uploader));

        // Own managed assets (standard, transformed, percent-encoded) are permitted and extracted canonically
        String ownStandard = "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov-1/img-1.jpg";
        String ownTransformed = "https://res.cloudinary.com/demo-cloud/image/upload/c_fill,w_600/v9/localserve/service-listings/prov-1/img-1.png";
        String ownEncoded = "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov%2D1/img%2D1.webp";
        assertThat(service.extractManagedPublicIdFromUrl(ownStandard))
                .contains("localserve/service-listings/prov-1/img-1");
        assertThat(service.extractManagedPublicIdFromUrl(ownTransformed))
                .contains("localserve/service-listings/prov-1/img-1");
        assertThat(service.extractManagedPublicIdFromUrl(ownEncoded))
                .contains("localserve/service-listings/prov-1/img-1");
        service.assertCanReferenceMediaUrl("prov-1", ownStandard);
        service.assertCanReferenceMediaUrl("prov-1", ownTransformed);
        service.assertCanReferenceMediaUrl("prov-1", ownEncoded);

        // External HTTPS URLs and other Cloudinary clouds remain permitted
        service.assertCanReferenceMediaUrl("prov-1", "https://cdn.example.com/photos/work-1.jpg");
        service.assertCanReferenceMediaUrl(
                "prov-1",
                "https://res.cloudinary.com/other-cloud/image/upload/v1/localserve/service-listings/prov-2/img-1.jpg"
        );

        // Cross-provider managed assets on our cloud (plain, transformed, encoded, repeated slashes, traversal) are rejected with 403
        for (String foreignManagedUrl : java.util.List.of(
                "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov-2/img-9.jpg",
                "https://res.cloudinary.com/demo-cloud/image/upload/c_scale,w_400/v2/localserve/service-listings/prov-2/img-9.jpg",
                "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov%2D2/img-9.jpg",
                "https://res.cloudinary.com/demo-cloud//image//upload//v1//localserve//service-listings//prov-2//img-9.jpg",
                "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/prov-1/../prov-2/img-9.jpg"
        )) {
            assertThatThrownBy(() -> service.assertCanReferenceMediaUrl("prov-1", foreignManagedUrl))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException apiEx = (ApiException) ex;
                        assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                    });
        }
    }
}
