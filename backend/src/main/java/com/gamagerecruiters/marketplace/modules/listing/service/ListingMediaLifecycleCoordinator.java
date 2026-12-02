package com.gamagerecruiters.marketplace.modules.listing.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAssetStatus;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingMediaAssetRepository;

/**
 * Coordinates lifecycle operations on application-managed Cloudinary listing assets so that
 * concurrent listing creation/update cannot attach an asset while it is being deleted, explicit
 * deletion or automatic removed-media cleanup cannot destroy an asset while an attachment is
 * being committed, and previously deleted assets can never be re-attached even after application
 * restarts or coordinator recreation.
 *
 * <p>Uses ordered 256-stripe locking (deadlock-free for multi-asset operations) combined with a
 * persistent MongoDB {@link ListingMediaAssetRepository} backing store ({@code listing_media_assets}).
 */
@Component
public class ListingMediaLifecycleCoordinator {

    private static final int STRIPE_COUNT = 256;

    private final ReentrantLock[] stripes = new ReentrantLock[STRIPE_COUNT];
    private final ListingMediaAssetRepository mediaAssetRepository;
    // Used only by lightweight unit tests that construct ListingServiceImpl without a Mongo repository.
    private final ConcurrentHashMap<String, ListingMediaAssetStatus> inMemoryFallbackStates;

    public ListingMediaLifecycleCoordinator() {
        this(null);
    }

    @Autowired
    public ListingMediaLifecycleCoordinator(ListingMediaAssetRepository mediaAssetRepository) {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new ReentrantLock();
        }
        this.mediaAssetRepository = mediaAssetRepository;
        this.inMemoryFallbackStates = mediaAssetRepository == null ? new ConcurrentHashMap<>() : null;
    }

    public boolean isPersistentBacked() {
        return mediaAssetRepository != null;
    }

    public <T> T executeWithAssetLocks(Collection<String> assetKeys, Supplier<T> action) {
        List<Integer> orderedStripes = resolveOrderedStripes(assetKeys);
        if (orderedStripes.isEmpty()) {
            return action.get();
        }
        List<ReentrantLock> acquired = new ArrayList<>(orderedStripes.size());
        try {
            for (int stripeIndex : orderedStripes) {
                ReentrantLock lock = stripes[stripeIndex];
                lock.lock();
                acquired.add(lock);
            }
            return action.get();
        } finally {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
        }
    }

    public void executeWithAssetLock(String assetKey, Runnable action) {
        if (assetKey == null || assetKey.isBlank()) {
            action.run();
            return;
        }
        executeWithAssetLocks(Collections.singletonList(assetKey), () -> {
            action.run();
            return null;
        });
    }

    public void recordUploaded(String providerId, String publicId) {
        String key = normalizeKey(publicId);
        if (key == null) {
            return;
        }
        if (mediaAssetRepository != null) {
            Instant now = Instant.now();
            ListingMediaAsset existing = mediaAssetRepository.findById(key).orElse(null);
            ListingMediaAsset asset = existing != null
                    ? existing
                    : new ListingMediaAsset(key, publicId.trim(), providerId, ListingMediaAssetStatus.ACTIVE, now, now, null);
            asset.setPublicId(publicId.trim());
            asset.setProviderId(providerId);
            asset.setStatus(ListingMediaAssetStatus.ACTIVE);
            if (asset.getCreatedAt() == null) {
                asset.setCreatedAt(now);
            }
            asset.setUpdatedAt(now);
            asset.setDeletedAt(null);
            mediaAssetRepository.save(asset);
            return;
        }
        inMemoryFallbackStates.put(key, ListingMediaAssetStatus.ACTIVE);
    }

    public ListingMediaAssetStatus markDeleting(String providerId, String publicId) {
        String key = normalizeKey(publicId);
        if (key == null) {
            return null;
        }
        if (mediaAssetRepository != null) {
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    Instant now = Instant.now();
                    ListingMediaAsset existing = mediaAssetRepository.findById(key).orElse(null);
                    ListingMediaAssetStatus previousStatus = existing != null ? existing.getStatus() : null;
                    if (previousStatus == ListingMediaAssetStatus.DELETED) {
                        return ListingMediaAssetStatus.DELETED;
                    }
                    ListingMediaAsset asset = existing != null
                            ? existing
                            : new ListingMediaAsset(key, publicId.trim(), providerId, ListingMediaAssetStatus.DELETING, now, now, null);
                    if (asset.getPublicId() == null || asset.getPublicId().isBlank()) {
                        asset.setPublicId(publicId.trim());
                    }
                    if ((asset.getProviderId() == null || asset.getProviderId().isBlank()) && providerId != null) {
                        asset.setProviderId(providerId);
                    }
                    asset.setStatus(ListingMediaAssetStatus.DELETING);
                    if (asset.getCreatedAt() == null) {
                        asset.setCreatedAt(now);
                    }
                    asset.setUpdatedAt(now);
                    mediaAssetRepository.save(asset);
                    return previousStatus;
                } catch (OptimisticLockingFailureException ex) {
                    if (attempt == 2) {
                        throw ex;
                    }
                }
            }
        }
        ListingMediaAssetStatus previous = inMemoryFallbackStates.get(key);
        if (previous != ListingMediaAssetStatus.DELETED) {
            inMemoryFallbackStates.put(key, ListingMediaAssetStatus.DELETING);
        }
        return previous;
    }

    public void markDeleted(String providerId, String publicId) {
        String key = normalizeKey(publicId);
        if (key == null) {
            return;
        }
        if (mediaAssetRepository != null) {
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    Instant now = Instant.now();
                    ListingMediaAsset existing = mediaAssetRepository.findById(key).orElse(null);
                    ListingMediaAsset asset = existing != null
                            ? existing
                            : new ListingMediaAsset(key, publicId.trim(), providerId, ListingMediaAssetStatus.DELETED, now, now, now);
                    if (asset.getPublicId() == null || asset.getPublicId().isBlank()) {
                        asset.setPublicId(publicId.trim());
                    }
                    if ((asset.getProviderId() == null || asset.getProviderId().isBlank()) && providerId != null) {
                        asset.setProviderId(providerId);
                    }
                    asset.setStatus(ListingMediaAssetStatus.DELETED);
                    if (asset.getCreatedAt() == null) {
                        asset.setCreatedAt(now);
                    }
                    if (asset.getDeletedAt() == null) {
                        asset.setDeletedAt(now);
                    }
                    asset.setUpdatedAt(now);
                    mediaAssetRepository.save(asset);
                    return;
                } catch (OptimisticLockingFailureException ex) {
                    if (attempt == 2) {
                        throw ex;
                    }
                }
            }
        }
        inMemoryFallbackStates.put(key, ListingMediaAssetStatus.DELETED);
    }

    public void assertAttachable(String providerId, Collection<String> assetKeys) {
        if (assetKeys == null || assetKeys.isEmpty()) {
            return;
        }
        Set<String> normalizedKeys = new LinkedHashSet<>();
        for (String rawKey : assetKeys) {
            String key = normalizeKey(rawKey);
            if (key != null) {
                normalizedKeys.add(key);
            }
        }
        if (normalizedKeys.isEmpty()) {
            return;
        }

        if (mediaAssetRepository != null) {
            Iterable<ListingMediaAsset> existingAssets = mediaAssetRepository.findAllById(normalizedKeys);
            if (existingAssets != null) {
                for (ListingMediaAsset asset : existingAssets) {
                    if (asset == null) {
                        continue;
                    }
                    ListingMediaAssetStatus status = asset.getStatus();
                    if (status == ListingMediaAssetStatus.DELETED || status == ListingMediaAssetStatus.DELETING) {
                        throw deletedConflictException();
                    }
                    if (providerId != null && !providerId.isBlank()
                            && asset.getProviderId() != null && !asset.getProviderId().isBlank()
                            && !asset.getProviderId().equals(providerId)) {
                        throw new ApiException(
                                HttpStatus.FORBIDDEN,
                                "MEDIA_OWNERSHIP_DENIED",
                                "You can only reference managed portfolio images uploaded to your own listing folder"
                        );
                    }
                }
            }
            return;
        }

        for (String key : normalizedKeys) {
            ListingMediaAssetStatus status = inMemoryFallbackStates.get(key);
            if (status == ListingMediaAssetStatus.DELETED || status == ListingMediaAssetStatus.DELETING) {
                throw deletedConflictException();
            }
        }
    }

    private ResourceConflictException deletedConflictException() {
        return new ResourceConflictException(
                "MEDIA_DELETED",
                "One or more portfolio images have already been deleted. Please upload the image again."
        );
    }

    private List<Integer> resolveOrderedStripes(Collection<String> assetKeys) {
        if (assetKeys == null || assetKeys.isEmpty()) {
            return List.of();
        }
        TreeSet<Integer> indices = new TreeSet<>();
        for (String rawKey : assetKeys) {
            String key = normalizeKey(rawKey);
            if (key != null) {
                indices.add(Math.floorMod(key.hashCode(), STRIPE_COUNT));
            }
        }
        return new ArrayList<>(indices);
    }

    private static String normalizeKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        String trimmed = rawKey.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }
}
