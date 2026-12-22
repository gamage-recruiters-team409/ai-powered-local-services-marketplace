package com.gamagerecruiters.marketplace.modules.listing.service;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse;

/**
 * Uploads validated service listing portfolio images (FR-LIST-004: JPG, PNG, WEBP up to 5 MB)
 * to Cloudinary using the shared {@code verificationCloudinary} client without modifying external modules.
 */
@Service
public class CloudinaryListingMediaStorageService implements ListingMediaUploadService {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryListingMediaStorageService.class);

    public static final long MAX_FILE_SIZE_BYTES = 5L * 1024L * 1024L;

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private static final String BASE_FOLDER = "localserve/service-listings";
    private static final String RESOURCE_TYPE = "image";
    private static final String DELIVERY_TYPE = "upload";
    private static final int MAX_FILENAME_LENGTH = 120;
    private static final Pattern SAFE_PROVIDER_SEGMENT_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,128}$");
    private static final Pattern SAFE_ASSET_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,128}$");
    private static final Pattern SUPPORTED_EXT_PATTERN = Pattern.compile("\\.(jpg|jpeg|png|webp)$", Pattern.CASE_INSENSITIVE);

    private final Cloudinary cloudinary;

    public CloudinaryListingMediaStorageService(
            @Qualifier("verificationCloudinary") Cloudinary cloudinary
    ) {
        this.cloudinary = cloudinary;
    }

    @Override
    public ListingMediaUploadResponse uploadPortfolioImage(String providerUserId, MultipartFile file) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PROVIDER_ID",
                    "Authenticated provider ID is required"
            );
        }

        if (file == null || file.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_FILE",
                    "Portfolio image file is required"
            );
        }

        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "FILE_TOO_LARGE",
                    "Each portfolio image must not exceed 5 MB"
            );
        }

        String rawContentType = file.getContentType();
        String normalizedContentType = rawContentType == null
                ? ""
                : rawContentType.trim().toLowerCase(Locale.ROOT);

        if (!ALLOWED_CONTENT_TYPES.contains(normalizedContentType)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_IMAGE_FORMAT",
                    "Only JPG, PNG, and WEBP portfolio images are supported"
            );
        }

        if (!isCloudinaryConfigured()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MEDIA_STORAGE_NOT_CONFIGURED",
                    "Direct cloud image upload is not configured on this server. Paste an HTTPS image URL instead."
            );
        }

        byte[] fileBytes;
        try {
            fileBytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_FILE",
                    "Unable to read uploaded portfolio image"
            );
        }

        if (fileBytes == null || fileBytes.length == 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_FILE",
                    "Portfolio image file is required"
            );
        }

        if (!matchesImageMagicBytes(normalizedContentType, fileBytes)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_FILE_SIGNATURE",
                    "Uploaded file content does not match the declared image format"
            );
        }

        String safeProviderId = safeProviderSegment(providerUserId);
        String targetFormat = resolveFormatExtension(normalizedContentType);
        String folderPath = BASE_FOLDER + "/" + safeProviderId;
        String scopedPublicId = folderPath + "/" + UUID.randomUUID();

        Map<String, Object> options = ObjectUtils.asMap(
                "resource_type", RESOURCE_TYPE,
                "type", DELIVERY_TYPE,
                "asset_folder", folderPath,
                "public_id", scopedPublicId,
                "use_filename", false,
                "unique_filename", false,
                "format", targetFormat,
                "overwrite", false
        );

        try {
            Map<?, ?> result = cloudinary.uploader().upload(fileBytes, options);
            String uploadedPublicId = result == null ? null : stringValue(result.get("public_id"));
            String secureUrl = result == null ? null : stringValue(result.get("secure_url"));

            if (uploadedPublicId == null || uploadedPublicId.isBlank()
                    || secureUrl == null || secureUrl.isBlank()
                    || !isStrictlyOwnedPublicId(providerUserId, uploadedPublicId)) {
                throw new ApiException(
                        HttpStatus.BAD_GATEWAY,
                        "MEDIA_UPLOAD_FAILED",
                        "Cloud storage returned an incomplete image response"
                );
            }

            String safeFileName = resolveSafeFileName(file.getOriginalFilename(), targetFormat);
            return new ListingMediaUploadResponse(
                    uploadedPublicId,
                    ensureSupportedUrlExtension(secureUrl, targetFormat),
                    safeFileName,
                    normalizedContentType,
                    file.getSize()
            );
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.warn("event=LISTING_MEDIA_UPLOAD_FAILED providerId={} cause={}",
                    providerUserId, ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "MEDIA_UPLOAD_FAILED",
                    "Portfolio image upload to cloud storage failed"
            );
        }
    }

    @Override
    public void deletePortfolioImageByPublicId(String providerUserId, String publicId) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PROVIDER_ID",
                    "Authenticated provider ID is required"
            );
        }
        String normalizedPublicId = validateOwnedPublicId(providerUserId, publicId);

        if (!isCloudinaryConfigured()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MEDIA_STORAGE_NOT_CONFIGURED",
                    "Direct cloud image storage is not configured on this server"
            );
        }

        try {
            Map<?, ?> destroyResult = cloudinary.uploader().destroy(
                    normalizedPublicId,
                    ObjectUtils.asMap(
                            "resource_type", RESOURCE_TYPE,
                            "type", DELIVERY_TYPE,
                            "invalidate", true
                    )
            );
            String outcome = destroyResult == null ? null : stringValue(destroyResult.get("result"));
            if (outcome != null && !"ok".equalsIgnoreCase(outcome) && !"not found".equalsIgnoreCase(outcome)) {
                log.warn("event=LISTING_MEDIA_DELETE_UNEXPECTED providerId={} publicId={} result={}",
                        providerUserId, normalizedPublicId, outcome);
                throw new ApiException(
                        HttpStatus.BAD_GATEWAY,
                        "MEDIA_DELETE_FAILED",
                        "Portfolio image deletion from cloud storage failed"
                );
            }
            log.info("event=LISTING_MEDIA_DELETED providerId={} publicId={} result={}",
                    providerUserId, normalizedPublicId, outcome == null ? "ok" : outcome);
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.warn("event=LISTING_MEDIA_DELETE_FAILED providerId={} publicId={} cause={}",
                    providerUserId, normalizedPublicId, ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "MEDIA_DELETE_FAILED",
                    "Portfolio image deletion from cloud storage failed"
            );
        }
    }

    @Override
    public boolean deletePortfolioImageByUrlBestEffort(String providerUserId, String imageUrl) {
        if (!hasText(providerUserId) || !hasText(imageUrl) || !isCloudinaryConfigured()) {
            return false;
        }
        Optional<String> ownedPublicId = extractOwnedPublicIdFromUrl(providerUserId, imageUrl);
        if (ownedPublicId.isEmpty()) {
            return false;
        }
        String publicId = ownedPublicId.get();
        try {
            Map<?, ?> destroyResult = cloudinary.uploader().destroy(
                    publicId,
                    ObjectUtils.asMap(
                            "resource_type", RESOURCE_TYPE,
                            "type", DELIVERY_TYPE,
                            "invalidate", true
                    )
            );
            String outcome = destroyResult == null ? null : stringValue(destroyResult.get("result"));
            boolean deleted = "ok".equalsIgnoreCase(outcome) || "not found".equalsIgnoreCase(outcome);
            log.info("event=LISTING_MEDIA_CLEANUP_RESULT providerId={} publicId={} result={}",
                    providerUserId, publicId, outcome == null ? "unknown" : outcome);
            return deleted;
        } catch (IOException | RuntimeException ex) {
            log.warn("event=LISTING_MEDIA_CLEANUP_FAILED providerId={} publicId={} cause={}",
                    providerUserId, publicId, ex.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public Optional<String> extractManagedPublicIdFromUrl(String imageUrl) {
        if (!hasText(imageUrl)) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = URI.create(imageUrl.trim());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        if (uri.getHost() == null || !"res.cloudinary.com".equalsIgnoreCase(uri.getHost())) {
            return Optional.empty();
        }
        String path = uri.getPath();
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        String normalizedPath = path.replaceAll("/+", "/");
        String configuredCloud = cloudinary != null && cloudinary.config != null
                ? cloudinary.config.cloudName
                : null;
        if (!hasText(configuredCloud)) {
            return Optional.empty();
        }
        String expectedUploadPrefix = "/" + configuredCloud.trim() + "/" + RESOURCE_TYPE + "/" + DELIVERY_TYPE + "/";
        if (!normalizedPath.toLowerCase(Locale.ROOT).startsWith(expectedUploadPrefix.toLowerCase(Locale.ROOT))) {
            return Optional.empty();
        }
        String remainder = normalizedPath.substring(expectedUploadPrefix.length());
        String managedPrefix = BASE_FOLDER + "/";
        String lowerRemainder = remainder.toLowerCase(Locale.ROOT);
        int managedStart = -1;
        if (lowerRemainder.startsWith(managedPrefix)) {
            managedStart = 0;
        } else {
            int nestedIdx = lowerRemainder.indexOf("/" + managedPrefix);
            if (nestedIdx >= 0) {
                managedStart = nestedIdx + 1;
            }
        }
        if (managedStart < 0) {
            return Optional.empty();
        }
        String managedTail = remainder.substring(managedStart);
        String withoutExtension = SUPPORTED_EXT_PATTERN.matcher(managedTail).replaceFirst("");
        if (!hasText(withoutExtension)) {
            return Optional.empty();
        }
        return Optional.of(withoutExtension);
    }

    @Override
    public Optional<String> extractOwnedPublicIdFromUrl(String providerUserId, String imageUrl) {
        if (!hasText(providerUserId) || !hasText(imageUrl)) {
            return Optional.empty();
        }
        return extractManagedPublicIdFromUrl(imageUrl)
                .filter(candidate -> isStrictlyOwnedPublicId(providerUserId, candidate));
    }

    @Override
    public void assertOwnedPublicId(String providerUserId, String publicId) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PROVIDER_ID",
                    "Authenticated provider ID is required"
            );
        }
        validateOwnedPublicId(providerUserId, publicId);
    }

    @Override
    public boolean isUnconfigured() {
        return !isCloudinaryConfigured();
    }

    @Override
    public void assertCanReferenceMediaUrl(String providerUserId, String imageUrl) {
        Optional<String> managedPublicId = extractManagedPublicIdFromUrl(imageUrl);
        if (managedPublicId.isEmpty()) {
            return;
        }
        if (!hasText(providerUserId) || !isStrictlyOwnedPublicId(providerUserId, managedPublicId.get())) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "MEDIA_OWNERSHIP_DENIED",
                    "You can only reference managed portfolio images uploaded to your own listing folder"
            );
        }
    }

    private String validateOwnedPublicId(String providerUserId, String rawPublicId) {
        if (rawPublicId == null || rawPublicId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_PUBLIC_ID",
                    "Media publicId is required"
            );
        }
        String trimmed = rawPublicId.trim();
        if (trimmed.contains("..") || trimmed.contains("\\") || trimmed.chars().anyMatch(Character::isWhitespace)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_PUBLIC_ID",
                    "Media publicId format is invalid"
            );
        }
        String expectedPrefix = expectedProviderPrefix(providerUserId);
        if (!trimmed.startsWith(expectedPrefix)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "MEDIA_OWNERSHIP_DENIED",
                    "You can only delete portfolio images uploaded to your own listing folder"
            );
        }
        String assetId = trimmed.substring(expectedPrefix.length());
        if (!SAFE_ASSET_ID_PATTERN.matcher(assetId).matches()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_PUBLIC_ID",
                    "Media publicId asset identifier is invalid"
            );
        }
        return trimmed;
    }

    private boolean isStrictlyOwnedPublicId(String providerUserId, String candidate) {
        if (!hasText(candidate) || candidate.contains("..") || candidate.contains("\\")) {
            return false;
        }
        String expectedPrefix = expectedProviderPrefix(providerUserId);
        if (!candidate.startsWith(expectedPrefix)) {
            return false;
        }
        String assetId = candidate.substring(expectedPrefix.length());
        return SAFE_ASSET_ID_PATTERN.matcher(assetId).matches();
    }

    private String expectedProviderPrefix(String providerUserId) {
        return BASE_FOLDER + "/" + safeProviderSegment(providerUserId) + "/";
    }

    private String safeProviderSegment(String providerUserId) {
        String trimmed = providerUserId.trim();
        if (SAFE_PROVIDER_SEGMENT_PATTERN.matcher(trimmed).matches()) {
            return trimmed;
        }
        String sanitized = trimmed.replaceAll("[^A-Za-z0-9_-]", "_");
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64);
        }
        return sanitized + "_" + shortSha256Hex(trimmed);
    }

    private String shortSha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 4; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", digest[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private boolean isCloudinaryConfigured() {
        if (cloudinary == null || cloudinary.config == null) {
            return false;
        }
        return hasText(cloudinary.config.cloudName)
                && hasText(cloudinary.config.apiKey)
                && hasText(cloudinary.config.apiSecret);
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private boolean matchesImageMagicBytes(String contentType, byte[] bytes) {
        return switch (contentType) {
            case "image/jpeg" -> isJpegSignature(bytes);
            case "image/png" -> isPngSignature(bytes);
            case "image/webp" -> isWebpSignature(bytes);
            default -> false;
        };
    }

    private boolean isJpegSignature(byte[] bytes) {
        return bytes != null && bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF;
    }

    private boolean isPngSignature(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && (bytes[1] & 0xFF) == 0x50
                && (bytes[2] & 0xFF) == 0x4E
                && (bytes[3] & 0xFF) == 0x47
                && (bytes[4] & 0xFF) == 0x0D
                && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A
                && (bytes[7] & 0xFF) == 0x0A;
    }

    private boolean isWebpSignature(byte[] bytes) {
        return bytes != null && bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    private String resolveFormatExtension(String contentType) {
        if ("image/png".equals(contentType)) {
            return "png";
        }
        if ("image/webp".equals(contentType)) {
            return "webp";
        }
        return "jpg";
    }

    private String ensureSupportedUrlExtension(String url, String fallbackExt) {
        String trimmed = url.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")) {
            return trimmed;
        }
        return trimmed + "." + fallbackExt;
    }

    private String resolveSafeFileName(String originalName, String fallbackExt) {
        if (originalName == null || originalName.isBlank()) {
            return "portfolio-image." + fallbackExt;
        }
        String normalizedPath = originalName.trim().replace('\\', '/');
        int lastSlash = normalizedPath.lastIndexOf('/');
        String leaf = lastSlash >= 0 ? normalizedPath.substring(lastSlash + 1) : normalizedPath;
        String cleaned = leaf
                .replaceAll("[^A-Za-z0-9._ -]", "")
                .replaceAll("\\s+", " ")
                .trim()
                .replaceAll("^[._ ]+", "");
        if (cleaned.length() > MAX_FILENAME_LENGTH) {
            cleaned = cleaned.substring(0, MAX_FILENAME_LENGTH).trim();
        }
        if (cleaned.isEmpty() || !cleaned.matches(".*[A-Za-z0-9].*")) {
            return "portfolio-image." + fallbackExt;
        }
        return cleaned;
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
