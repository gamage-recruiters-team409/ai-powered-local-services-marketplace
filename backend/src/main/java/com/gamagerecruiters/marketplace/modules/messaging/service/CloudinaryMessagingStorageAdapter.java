package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;

/**
 * Uploads validated chat attachment images (JPEG, PNG, WEBP up to 5 MB) to Cloudinary using the
 * shared {@code verificationCloudinary} client. Only scope IDs and exception classes are logged.
 */
@Component
public class CloudinaryMessagingStorageAdapter implements MessagingStoragePort {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryMessagingStorageAdapter.class);
    private static final String BASE_FOLDER = "localserve/messaging";
    private static final String RESOURCE_TYPE = "image";
    private static final String DELIVERY_TYPE = "authenticated";
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[^A-Za-z0-9_-]");

    private final Cloudinary cloudinary;

    public CloudinaryMessagingStorageAdapter(@Qualifier("verificationCloudinary") Cloudinary cloudinary) {
        this.cloudinary = cloudinary;
    }

    @Override
    public boolean isAvailable() {
        return cloudinary != null
                && cloudinary.config != null
                && hasText(cloudinary.config.cloudName)
                && hasText(cloudinary.config.apiKey)
                && hasText(cloudinary.config.apiSecret);
    }

    @Override
    public StoredChatImage store(String scopeId, byte[] content, ChatImageType type) {
        if (!isAvailable()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image uploads are temporarily unavailable. You can still send text messages."
            );
        }
        String safeScope = sanitizeScope(scopeId);
        String folderPath = BASE_FOLDER + "/" + safeScope;
        String publicId = folderPath + "/" + UUID.randomUUID();

        Map<String, Object> options = ObjectUtils.asMap(
                "resource_type", RESOURCE_TYPE,
                "type", DELIVERY_TYPE,
                "asset_folder", folderPath,
                "public_id", publicId,
                "use_filename", false,
                "unique_filename", false,
                "format", type.format(),
                "overwrite", false
        );

        try {
            Map<?, ?> result = cloudinary.uploader().upload(content, options);
            String uploadedPublicId = result == null ? null : stringValue(result.get("public_id"));
            String secureUrl = result == null ? null : stringValue(result.get("secure_url"));
            if (!hasText(uploadedPublicId) || !hasText(secureUrl)
                    || !secureUrl.trim().toLowerCase(Locale.ROOT).startsWith("https://")) {
                throw new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "ATTACHMENT_UPLOAD_FAILED",
                        "Image storage returned an incomplete response. Please try again."
                );
            }
            return new StoredChatImage(uploadedPublicId.trim(), secureUrl.trim(), type.format());
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.warn("event=MESSAGING_ATTACHMENT_UPLOAD_FAILED scopeId={} cause={}",
                    safeScope, ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_UPLOAD_FAILED",
                    "Image upload failed. You can still send text messages or try again."
            );
        }
    }

    @Override
    public String signedUrl(String publicId, String format, Instant expiresAt) {
        if (!hasText(publicId) || !isAvailable()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image storage is temporarily unavailable."
            );
        }
        try {
            return cloudinary.privateDownload(
                    publicId.trim(),
                    format,
                    ObjectUtils.asMap(
                            "resource_type", RESOURCE_TYPE,
                            "type", DELIVERY_TYPE,
                            "expires_at", expiresAt.getEpochSecond(),
                            "attachment", false
                    )
            );
        } catch (Exception ex) {
            log.warn("event=MESSAGING_ATTACHMENT_SIGNED_URL_FAILED publicId={} cause={}",
                    publicId, ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image storage is temporarily unavailable."
            );
        }
    }

    @Override
    public void delete(String publicId) {
        if (!hasText(publicId)) {
            return;
        }
        if (!isAvailable()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image storage is temporarily unavailable."
            );
        }
        try {
            cloudinary.uploader().destroy(
                    publicId.trim(),
                    ObjectUtils.asMap(
                            "resource_type", RESOURCE_TYPE,
                            "type", DELIVERY_TYPE,
                            "invalidate", true
                    )
            );
        } catch (IOException | RuntimeException ex) {
            log.warn("event=MESSAGING_ATTACHMENT_DELETE_FAILED publicId={} cause={}",
                    publicId, ex.getClass().getSimpleName());
            throw new IllegalStateException("Attachment deletion failed for " + publicId, ex);
        }
    }

    @Override
    public void deleteBestEffort(String publicId) {
        if (!hasText(publicId) || !isAvailable()) {
            return;
        }
        try {
            cloudinary.uploader().destroy(
                    publicId.trim(),
                    ObjectUtils.asMap(
                            "resource_type", RESOURCE_TYPE,
                            "type", DELIVERY_TYPE,
                            "invalidate", true
                    )
            );
        } catch (IOException | RuntimeException ex) {
            log.warn("event=MESSAGING_ATTACHMENT_DELETE_FAILED publicId={} cause={}",
                    publicId, ex.getClass().getSimpleName());
        }
    }

    private static String sanitizeScope(String scopeId) {
        if (!hasText(scopeId)) {
            return "general";
        }
        String sanitized = SAFE_SEGMENT.matcher(scopeId.trim()).replaceAll("_");
        return sanitized.isEmpty() ? "general" : sanitized;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
