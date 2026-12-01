
package com.gamagerecruiters.marketplace.modules.provider.service;

import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileModerationSummary;

/**
 * Internal WP02 moderation integration for WP09.
 *
 * profileId always means ProviderProfile MongoDB document ID.
 * It is not the provider USER ID.
 *
 * The calling module must authorize the moderator before
 * invoking hide/restore.
 */
public interface ProviderProfileModerationFacade {

    /**
     * Return a safe profile summary for a moderation case.
     *
     * Legacy profiles without moderation state are VISIBLE
     * with moderationRevision = 0.
     */
    ProviderProfileModerationSummary getProfileForModeration(
            String profileId
    );

    /**
     * Hide a reported profile from public visibility.
     *
     * Does not change verification, voluntary activity,
     * booking eligibility, or existing bookings.
     *
     * expectedRevision must match the current moderation revision.
     * A mismatch produces HTTP 409.
     */
    ProviderProfileModerationSummary hideProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    );

    /**
     * Restore a previously hidden profile for future appeals.
     *
     * Does not approve verification or reactivate a
     * voluntarily paused provider.
     */
    ProviderProfileModerationSummary restoreProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    );

    /**
     * Public-read visibility guard using the PROFILE document ID.
     * Missing profiles and hidden profiles return false.
     */
    boolean isProfilePubliclyVisible(String profileId);

    /**
     * Public discovery visibility guard using the provider USER ID.
     * This distinction is important for other marketplace modules.
     */
    boolean isProviderPubliclyVisible(String providerUserId);
}
