
package com.gamagerecruiters.marketplace.modules.provider.dto;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileVisibilityStatus;

/**
 * Safe, read-only content exposed to the internal moderation module.
 *
 * No payout, verification-document, or private storage details
 * are included.
 */
public record ProviderProfileModerationSummary(
        String profileId,
        String providerUserId,
        String displayName,
        String excerpt,
        ProviderProfileVisibilityStatus visibilityStatus,
        long moderationRevision
) {
}
