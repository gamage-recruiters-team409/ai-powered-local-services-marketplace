package com.gamagerecruiters.marketplace.modules.verification.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderType;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;

/**
 * Admin-only provider verification details.
 * Includes read-only provider contact/category data independently from the
 * review queue so a completed (e.g. REJECTED) case still displays correctly.
 */
public record AdminVerificationDetailResponse(
        String providerId,
        String verificationId,
        String displayName,
        ProviderType providerType,
        String district,
        String city,
        String bio,
        Integer experienceYears,
        ProviderVerificationStatus status,
        Instant submittedAt,
        Instant reviewedAt,
        String decisionReason,
        List<VerificationDocumentResponse> documents,
        String profileImageUrl,
        String email,
        List<String> categoryIds
) {
    public AdminVerificationDetailResponse {
        categoryIds = categoryIds == null ? List.of() : List.copyOf(categoryIds);
    }

    /** Original thirteen-field constructor remains available. */
    public AdminVerificationDetailResponse(
            String providerId,
            String verificationId,
            String displayName,
            ProviderType providerType,
            String district,
            String city,
            String bio,
            Integer experienceYears,
            ProviderVerificationStatus status,
            Instant submittedAt,
            Instant reviewedAt,
            String decisionReason,
            List<VerificationDocumentResponse> documents
    ) {
        this(providerId, verificationId, displayName, providerType, district, city,
                bio, experienceYears, status, submittedAt, reviewedAt,
                decisionReason, documents, null, null, List.of());
    }

    /** Fourteen-field constructor preserves existing profile-photo callers/tests. */
    public AdminVerificationDetailResponse(
            String providerId,
            String verificationId,
            String displayName,
            ProviderType providerType,
            String district,
            String city,
            String bio,
            Integer experienceYears,
            ProviderVerificationStatus status,
            Instant submittedAt,
            Instant reviewedAt,
            String decisionReason,
            List<VerificationDocumentResponse> documents,
            String profileImageUrl
    ) {
        this(providerId, verificationId, displayName, providerType, district, city,
                bio, experienceYears, status, submittedAt, reviewedAt,
                decisionReason, documents, profileImageUrl, null, List.of());
    }
}
