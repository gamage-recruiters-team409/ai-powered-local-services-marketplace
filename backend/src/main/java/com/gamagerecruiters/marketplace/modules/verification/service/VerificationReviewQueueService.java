package com.gamagerecruiters.marketplace.modules.verification.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationReviewQueueItemResponse;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

/**
 * Read-only WP02 Admin review queue.
 *
 * This service does not change verification statuses or
 * existing Admin verification decision workflows.
 */
@Service
public class VerificationReviewQueueService {

    private static final List<ProviderVerificationStatus> REVIEW_QUEUE_STATUSES =
            List.of(
                    ProviderVerificationStatus.SUBMITTED,
                    ProviderVerificationStatus.UNDER_REVIEW,
                    ProviderVerificationStatus.RESUBMISSION_REQUESTED,
                    ProviderVerificationStatus.APPROVED
            );

    private final ProviderVerificationRepository providerVerificationRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final UserInternalService userInternalService;

    public VerificationReviewQueueService(
            ProviderVerificationRepository providerVerificationRepository,
            ProviderProfileRepository providerProfileRepository,
            VerificationDocumentRepository verificationDocumentRepository,
            UserInternalService userInternalService
    ) {
        this.providerVerificationRepository = providerVerificationRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.verificationDocumentRepository = verificationDocumentRepository;
        this.userInternalService = userInternalService;
    }

    /**
     * Includes active review cases, resubmission requests and approved cases.
     *
     * A RESUBMISSION_REQUESTED case is available for viewing/tracking,
     * but it cannot be approved or rejected again until updated documents
     * are submitted. APPROVED cases remain visible for read-only viewing.
     */
    public List<AdminVerificationReviewQueueItemResponse> getReviewQueue() {
        return providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(REVIEW_QUEUE_STATUSES)
                .stream()
                .map(this::toQueueItem)
                .toList();
    }

    private AdminVerificationReviewQueueItemResponse toQueueItem(
            ProviderVerification verification
    ) {
        String providerId = verification.getProviderId();

        ProviderProfile profile = providerProfileRepository
                .findById(providerId)
                .orElse(null);

        String email = profile == null
                ? null
                : findProviderEmail(profile.getUserId());

        long documentCount = verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc(providerId)
                .size();

        return new AdminVerificationReviewQueueItemResponse(
                providerId,
                verification.getId(),
                profile == null
                        ? "Provider profile unavailable"
                        : profile.getDisplayName(),
                email,
                profile == null ? null : profile.getProviderType(),
                profile == null ? null : profile.getDistrict(),
                profile == null ? null : profile.getCity(),
                profile == null ? List.of() : profile.getCategoryIds(),
                verification.getStatus(),
                verification.getSubmittedAt(),
                documentCount
        );
    }

    /**
     * Uses the existing read-only Authentication service.
     *
     * If a legacy provider has no matching user record,
     * the queue remains usable and the email is omitted.
     * Other unexpected failures are not silently swallowed.
     */
    private String findProviderEmail(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }

        try {
            UserInternalService.UserContact contact =
                    userInternalService.getContactById(userId);

            return contact == null ? null : contact.email();
        } catch (ResourceNotFoundException exception) {
            return null;
        }
    }
}
