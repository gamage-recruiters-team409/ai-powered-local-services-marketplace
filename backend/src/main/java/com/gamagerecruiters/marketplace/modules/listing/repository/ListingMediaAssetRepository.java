package com.gamagerecruiters.marketplace.modules.listing.repository;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset;

/**
 * Internal MongoDB repository for persistent managed listing media lifecycle state.
 * Other modules must interact through {@code ListingService}.
 */
public interface ListingMediaAssetRepository extends MongoRepository<ListingMediaAsset, String> {
}
