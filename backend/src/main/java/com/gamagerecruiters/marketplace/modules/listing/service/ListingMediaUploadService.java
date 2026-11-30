package com.gamagerecruiters.marketplace.modules.listing.service;

import java.util.Optional;

import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse;

/**
 * Port for uploading and safely cleaning up validated portfolio images for WP03 service listings (FR-LIST-004).
 */
public interface ListingMediaUploadService {

    ListingMediaUploadResponse uploadPortfolioImage(String providerUserId, MultipartFile file);

    /**
     * Destroys a provider-owned portfolio image by Cloudinary {@code publicId} after verifying
     * it belongs strictly under {@code localserve/service-listings/{providerId}/}.
     */
    default void deletePortfolioImageByPublicId(String providerUserId, String publicId) {
        // Default no-op for lightweight test doubles
    }

    /**
     * Best-effort cleanup of a removed portfolio image URL after a listing update is persisted.
     * Ignores external (non-Cloudinary) URLs and logs cloud errors without failing the listing save.
     *
     * @return {@code true} if an owned Cloudinary asset was destroyed, {@code false} if skipped or failed
     */
    default boolean deletePortfolioImageByUrlBestEffort(String providerUserId, String imageUrl) {
        return false;
    }

    /**
     * Extracts the canonical application-managed Cloudinary {@code publicId} from an image URL
     * whenever it points to this server's configured Cloudinary cloud under the managed
     * {@code localserve/service-listings/} namespace, regardless of owning provider.
     */
    default Optional<String> extractManagedPublicIdFromUrl(String imageUrl) {
        return Optional.empty();
    }

    /**
     * Extracts the canonical provider-owned Cloudinary {@code publicId} from an image URL when
     * the URL belongs to this server's configured Cloudinary cloud and the provider's listing folder.
     */
    default Optional<String> extractOwnedPublicIdFromUrl(String providerUserId, String imageUrl) {
        return Optional.empty();
    }

    /**
     * Validates that a managed Cloudinary {@code publicId} is well-formed and strictly owned by
     * {@code providerUserId}. Throws 400/403 if invalid or owned by another provider.
     */
    default void assertOwnedPublicId(String providerUserId, String publicId) {
        // Default no-op for lightweight test doubles
    }

    /**
     * Reports whether direct cloud media storage credentials are missing on this server.
     */
    default boolean isUnconfigured() {
        return false;
    }

    /**
     * Enforces ownership of application-managed Cloudinary asset URLs at the listing create/update
     * boundary while permitting legitimate external HTTPS image URLs.
     */
    default void assertCanReferenceMediaUrl(String providerUserId, String imageUrl) {
        // Default no-op for lightweight test doubles
    }
}
