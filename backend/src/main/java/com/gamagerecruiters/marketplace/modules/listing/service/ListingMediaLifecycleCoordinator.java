package com.gamagerecruiters.marketplace.modules.listing.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;

/**
 * Coordinates lifecycle operations on application-managed Cloudinary listing assets so that
 * concurrent listing creation/update cannot attach an asset while it is being deleted, and
 * explicit deletion or automatic removed-media cleanup cannot destroy an asset while an
 * attachment is being committed.
 *
 * <p>Locks are acquired across a fixed stripe table in strictly ascending stripe order,
 * preventing deadlocks when a listing attaches multiple managed assets at once.
 */
@Component
public class ListingMediaLifecycleCoordinator {

    private static final int STRIPE_COUNT = 256;
    private static final Duration DELETED_TOMBSTONE_TTL = Duration.ofHours(24);
    private static final int MAX_DELETED_TOMBSTONES = 10_000;

    private final ReentrantLock[] stripes = new ReentrantLock[STRIPE_COUNT];
    private final ConcurrentHashMap<String, Instant> deletedAssets = new ConcurrentHashMap<>();

    public ListingMediaLifecycleCoordinator() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new ReentrantLock();
        }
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

    public void assertNotDeleted(Collection<String> assetKeys) {
        if (assetKeys == null || assetKeys.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (String rawKey : assetKeys) {
            String key = normalizeKey(rawKey);
            if (key == null) {
                continue;
            }
            Instant deletedAt = deletedAssets.get(key);
            if (deletedAt != null) {
                if (deletedAt.plus(DELETED_TOMBSTONE_TTL).isAfter(now)) {
                    throw new ResourceConflictException(
                            "MEDIA_DELETED",
                            "One or more portfolio images have already been deleted. Please upload the image again."
                    );
                }
                deletedAssets.remove(key, deletedAt);
            }
        }
    }

    public void markDeleted(String assetKey) {
        String key = normalizeKey(assetKey);
        if (key == null) {
            return;
        }
        Instant now = Instant.now();
        if (deletedAssets.size() >= MAX_DELETED_TOMBSTONES) {
            evictExpiredOrOldest(now);
        }
        deletedAssets.put(key, now);
    }

    public void clearDeleted(String assetKey) {
        String key = normalizeKey(assetKey);
        if (key != null) {
            deletedAssets.remove(key);
        }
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

    private void evictExpiredOrOldest(Instant now) {
        Instant cutoff = now.minus(DELETED_TOMBSTONE_TTL);
        Iterator<Map.Entry<String, Instant>> iterator = deletedAssets.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Instant> entry = iterator.next();
            if (entry.getValue().isBefore(cutoff)) {
                iterator.remove();
            }
        }
        if (deletedAssets.size() >= MAX_DELETED_TOMBSTONES) {
            deletedAssets.clear();
        }
    }

    private static String normalizeKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        String trimmed = rawKey.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }
}
