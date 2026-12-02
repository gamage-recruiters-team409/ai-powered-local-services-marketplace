
package com.gamagerecruiters.marketplace.modules.verification.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderType;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;

/**
 * Enriched item for the WP02 Admin verification review queue.
 *
 * Kept separate from AdminVerificationQueueItemResponse
 * to preserve the existing pending-queue API contract.
 */
public record AdminVerificationReviewQueueItemResponse(
        String providerId,
        String verificationId,
        String displayName,
        String email,
        ProviderType providerType,
        String district,
        String city,
        List<String> categoryIds,
        ProviderVerificationStatus status,
        Instant submittedAt,
        long documentCount
) {
    public AdminVerificationReviewQueueItemResponse {
        categoryIds = categoryIds == null
                ? List.of()
                : List.copyOf(categoryIds);
    }
}
