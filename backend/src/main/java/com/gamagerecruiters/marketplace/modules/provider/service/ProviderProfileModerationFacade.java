
package com.gamagerecruiters.marketplace.modules.provider.service;

import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileModerationSummary;

/**
 * Internal WP02 moderation integration contract for WP09 and WP04.
 *
 * IMPORTANT:
 * - profileId is the ProviderProfile MongoDB document ID.
 * - providerUserId is the authenticated provider USER ID.
 * - Moderation visibility is independent of provider verification,
 *   voluntary activity, and discovery eligibility.
 *
 * The calling moderation module must authorize the moderator
 * using its authenticated security context.
 */
public interface ProviderProfileModerationFacade {

    /**
     * Returns a safe read-only summary for the moderation case.
     *
     * Legacy profiles without a moderation-state record are
     * treated as VISIBLE with moderationRevision 0.
     *
     * @param profileId ProviderProfile document ID
     */
    ProviderProfileModerationSummary getProfileForModeration(
            String profileId
    );

    /**
     * Hides the profile from moderation-eligible public visibility.
     *
     * A successful operation increments moderationRevision.
     * A stale revision results in HTTP 409.
     *
     * Does not change provider verification, voluntary activity,
     * payout information, or existing bookings.
     *
     * The caller must derive moderatorId from its authenticated
     * security context, not from untrusted request data.
     */
    ProviderProfileModerationSummary hideProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    );

    /**
     * Restores the moderation visibility state for future appeals.
     *
     * Restoring visibility does NOT automatically:
     * - Approve provider verification.
     * - Reactivate a voluntarily paused provider.
     * - Make the provider eligible for public discovery.
     * - Change existing bookings.
     *
     * A stale revision results in HTTP 409.
     */
    ProviderProfileModerationSummary restoreProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    );

    /**
     * Checks only moderation visibility using the profile document ID.
     *
     * Returns false for missing or moderation-hidden profiles.
     *
     * IMPORTANT: true means NOT HIDDEN BY MODERATION ONLY.
     * It does NOT establish verified status, voluntary activity,
     * publication eligibility, or public discovery eligibility.
     *
     * WP04 must combine this check with its existing verification,
     * activity, listing, and discovery restrictions.
     */
    boolean isProfilePubliclyVisible(String profileId);

    /**
     * Checks only moderation visibility using the provider USER ID.
     *
     * Returns false for missing or moderation-hidden providers.
     *
     * IMPORTANT: true is NOT a complete public-eligibility decision.
     * WP04 must continue applying existing verification, voluntary
     * activity, and discovery restrictions independently.
     *
     * A moderation restore must never bypass those restrictions.
     */
    boolean isProviderPubliclyVisible(String providerUserId);
}
