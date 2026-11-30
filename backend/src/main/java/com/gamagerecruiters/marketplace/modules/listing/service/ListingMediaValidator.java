package com.gamagerecruiters.marketplace.modules.listing.service;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Validates and sanitizes service listing media URLs (FR-LIST-004):
 * 1 to 8 valid HTTPS image URLs ending in jpg/jpeg/png/webp on publish,
 * blocking loopback/private network hosts and ensuring {@code coverImageUrl}
 * belongs to the listing's images.
 */
@Component
public class ListingMediaValidator {

    public static final int MAX_IMAGES = 8;
    public static final int MAX_URL_LENGTH = 2048;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".jpg", ".jpeg", ".png", ".webp");
    private static final Pattern IPV4_LITERAL_PATTERN = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    public ValidatedMedia validate(List<String> rawImages, String rawCoverImageUrl, boolean publishing) {
        LinkedHashSet<String> sanitized = new LinkedHashSet<>();
        if (rawImages != null) {
            for (String rawUrl : rawImages) {
                if (rawUrl == null || rawUrl.isBlank()) {
                    throw new ApiException(
                            HttpStatus.BAD_REQUEST,
                            "INVALID_MEDIA_URL",
                            "Image URLs must not be blank"
                    );
                }
                String trimmed = rawUrl.trim();
                validateImageUrl(trimmed);
                sanitized.add(trimmed);
            }
        }

        if (sanitized.size() > MAX_IMAGES) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "TOO_MANY_IMAGES",
                    "A listing can contain at most " + MAX_IMAGES + " images"
            );
        }

        if (publishing && sanitized.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "LISTING_IMAGES_REQUIRED",
                    "At least 1 valid image URL is required before publishing a listing"
            );
        }

        List<String> imageList = new ArrayList<>(sanitized);
        String coverImage = resolveCoverImageUrl(rawCoverImageUrl, imageList);
        return new ValidatedMedia(imageList, coverImage);
    }

    private void validateImageUrl(String url) {
        if (url.length() > MAX_URL_LENGTH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_URL",
                    "Image URL must not exceed " + MAX_URL_LENGTH + " characters"
            );
        }

        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            String path = uri.getPath();

            if (scheme == null
                    || !"https".equalsIgnoreCase(scheme)
                    || uri.getUserInfo() != null
                    || host == null
                    || host.isBlank()
                    || path == null
                    || path.isBlank()
                    || isDisallowedHost(host)) {
                throw invalidUrlException();
            }

            String lowerPath = path.toLowerCase(Locale.ROOT);
            boolean supportedExtension = ALLOWED_EXTENSIONS.stream().anyMatch(lowerPath::endsWith);
            if (!supportedExtension) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "UNSUPPORTED_IMAGE_FORMAT",
                        "Image URL must point to a JPG, JPEG, PNG, or WEBP file"
                );
            }
        } catch (URISyntaxException e) {
            throw invalidUrlException();
        }
    }

    private boolean isDisallowedHost(String rawHost) {
        String host = rawHost.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty()
                || "localhost".equals(host)
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")) {
            return true;
        }
        if (IPV4_LITERAL_PATTERN.matcher(host).matches() || host.contains(":")) {
            try {
                InetAddress addr = InetAddress.getByName(host);
                if (addr.isAnyLocalAddress()
                        || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()
                        || addr.isMulticastAddress()) {
                    return true;
                }
                byte[] bytes = addr.getAddress();
                if (bytes.length == 4) {
                    int b0 = bytes[0] & 0xFF;
                    int b1 = bytes[1] & 0xFF;
                    // Carrier-grade NAT 100.64.0.0/10 and 0.0.0.0/8
                    if (b0 == 0 || (b0 == 100 && b1 >= 64 && b1 <= 127)) {
                        return true;
                    }
                } else if (bytes.length == 16) {
                    // IPv6 Unique Local Address fc00::/7
                    int firstByte = bytes[0] & 0xFF;
                    if ((firstByte & 0xFE) == 0xFC) {
                        return true;
                    }
                }
            } catch (UnknownHostException ex) {
                return true;
            }
        } else if (!host.contains(".")) {
            // Single-label internal hostnames (e.g. "mongo", "backend")
            return true;
        }
        return false;
    }

    private String resolveCoverImageUrl(String rawCoverImageUrl, List<String> images) {
        if (rawCoverImageUrl == null || rawCoverImageUrl.isBlank()) {
            return images.isEmpty() ? null : images.get(0);
        }

        String trimmedCover = rawCoverImageUrl.trim();
        validateImageUrl(trimmedCover);
        if (!images.contains(trimmedCover)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_COVER_IMAGE",
                    "coverImageUrl must match one of the listing images"
            );
        }
        return trimmedCover;
    }

    private ApiException invalidUrlException() {
        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_MEDIA_URL",
                "Image URL must be a valid public HTTPS URL"
        );
    }

    public record ValidatedMedia(List<String> images, String coverImageUrl) {
    }
}
