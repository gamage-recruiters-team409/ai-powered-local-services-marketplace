package com.gamagerecruiters.marketplace.modules.review.service;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewFlagCounts;

/**
 * Public read API of the stored rating aggregates (FR-REV-004) for other modules:
 * provider profile (WP03), search/comparison (WP04), AI ranking, analytics and the Admin Console.
 * Ratings come from PUBLISHED reviews only and are kept up to date by the review module.
 */
public interface ReviewRatingFacade {

    /** Average (one decimal) and count for a provider; 0.0 / 0 when it has no published reviews. */
    RatingAggregate getProviderRating(String providerId);

    /** Average (one decimal) and count for a listing; 0.0 / 0 when it has no published reviews. */
    RatingAggregate getListingRating(String listingId);

    /**
     * Marketplace-wide rating for the Admin Console "Average Rating" card: every PUBLISHED review counts once
     * (review-weighted average, one decimal; 0.0 / 0 when there are none). subjectId is {@code "MARKETPLACE"}.
     * Read live with one aggregation, so it is always current.
     */
    RatingAggregate getMarketplaceAverageRating();

    /**
     * Number of reviews waiting for a moderation decision, for the Admin Console "Reported Content" card:
     * reviews held by the automated checks (AWAITING_MODERATION) plus PUBLISHED reviews with open user reports.
     * Same rule as the "All" tab of the review moderation queue (S14), so the card and the queue always agree.
     */
    long countReportedReviews();

    /**
     * Per-period provider ratings for analytics (WP10): PUBLISHED reviews created in {@code [from, to)}, grouped by
     * provider – average (one decimal) and count. Every requested provider is in the result (0.0 / 0 when it has no
     * such reviews); blank IDs are ignored. Read live with one aggregation.
     */
    Map<String, RatingAggregate> getProviderRatingsBetween(Collection<String> providerIds, Instant from, Instant to);

    /**
     * Review flags raised in {@code [from, to)} for analytics (WP10): user reports by reason (report time), reviews
     * held by the automated checks by flag (hold time) and reviews removed by a moderator (removal time).
     */
    ReviewFlagCounts countReviewFlagsBetween(Instant from, Instant to);
}
