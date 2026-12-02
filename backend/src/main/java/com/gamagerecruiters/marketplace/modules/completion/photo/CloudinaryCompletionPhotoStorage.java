package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;

/**
 * Completion photos on Cloudinary, reusing the existing {@code verificationCloudinary} bean from WP02
 * (VerificationCloudinaryConfig, confirmed by Hiba) – no new configuration or credentials.
 *
 * <p>Photos show a customer's home, so they are stored as {@code type=authenticated} (private) assets under
 * {@code completion/<bookingId>/} with a random public id; the original file name is never sent. They are only shown
 * through signed links that expire (the same approach as the WP09 dispute evidence). Only ids are logged.
 */
@Component
public class CloudinaryCompletionPhotoStorage implements CompletionPhotoStorage {

    static final String DELIVERY_TYPE = "authenticated";
    static final String RESOURCE_TYPE = "image";
    static final String FOLDER_PREFIX = "completion/";

    private static final Logger log = LoggerFactory.getLogger(CloudinaryCompletionPhotoStorage.class);

    private final Cloudinary cloudinary;

    public CloudinaryCompletionPhotoStorage(@Qualifier("verificationCloudinary") Cloudinary cloudinary) {
        this.cloudinary = cloudinary;
    }

    @Override
    public boolean isAvailable() {
        return hasText(cloudinary.config.cloudName) && hasText(cloudinary.config.apiKey)
                && hasText(cloudinary.config.apiSecret);
    }

    @Override
    public StoredPhoto store(String bookingId, byte[] content, CompletionPhotoType type) {
        Map<?, ?> options = ObjectUtils.asMap(
                "resource_type", RESOURCE_TYPE,
                "type", DELIVERY_TYPE,
                "folder", FOLDER_PREFIX + bookingId,
                "public_id", UUID.randomUUID().toString(),
                "format", type.format(),
                "overwrite", false,
                "use_filename", false,
                "unique_filename", false);
        try {
            Map<?, ?> result = cloudinary.uploader().upload(content, options);
            Object publicId = result.get("public_id");
            Object format = result.get("format");
            if (publicId == null) {
                throw new IllegalStateException("Photo storage returned no reference");
            }
            return new StoredPhoto(publicId.toString(), format == null ? type.format() : format.toString());
        } catch (IOException ex) {
            log.error("event=COMPLETION_PHOTO_STORE_FAILED bookingId={} cause={}", bookingId, ex.getClass().getSimpleName());
            throw new IllegalStateException("Completion photo upload failed", ex);
        }
    }

    @Override
    public String signedUrl(String publicId, String format, Instant expiresAt) {
        try {
            return cloudinary.privateDownload(publicId, format, ObjectUtils.asMap(
                    "resource_type", RESOURCE_TYPE,
                    "type", DELIVERY_TYPE,
                    "expires_at", expiresAt.getEpochSecond(),
                    "attachment", false));
        } catch (Exception ex) {
            throw new IllegalStateException("Completion photo link could not be created", ex);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
