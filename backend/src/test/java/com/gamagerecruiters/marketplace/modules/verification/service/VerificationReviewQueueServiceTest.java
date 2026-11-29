
package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderType;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationReviewQueueItemResponse;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

@ExtendWith(MockitoExtension.class)
class VerificationReviewQueueServiceTest {

    @Mock
    private ProviderVerificationRepository providerVerificationRepository;

    @Mock
    private ProviderProfileRepository providerProfileRepository;

    @Mock
    private VerificationDocumentRepository verificationDocumentRepository;

    @Mock
    private UserInternalService userInternalService;

    @InjectMocks
    private VerificationReviewQueueService service;

    @Test
    void reviewQueueIncludesSubmittedUnderReviewAndResubmissionRequested() {
        ProviderVerification submitted = verification(
                "provider-1",
                ProviderVerificationStatus.SUBMITTED
        );

        ProviderVerification underReview = verification(
                "provider-2",
                ProviderVerificationStatus.UNDER_REVIEW
        );

        ProviderVerification resubmission = verification(
                "provider-3",
                ProviderVerificationStatus.RESUBMISSION_REQUESTED
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(
                        submitted,
                        underReview,
                        resubmission
                ));

        Map<String, ProviderProfile> profiles = Map.of(
                "provider-1", profile("provider-1"),
                "provider-2", profile("provider-2"),
                "provider-3", profile("provider-3")
        );

        when(providerProfileRepository.findById(anyString()))
                .thenAnswer(invocation -> Optional.of(
                        profiles.get(invocation.getArgument(0))
                ));

        when(userInternalService.getContactById(anyString()))
                .thenAnswer(invocation -> {
                    String userId = invocation.getArgument(0);

                    return new UserInternalService.UserContact(
                            userId,
                            "Test Provider",
                            userId + "@example.com",
                            UserStatus.ACTIVE
                    );
                });

        when(verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc(anyString()))
                .thenReturn(List.of());

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(3, result.size());

        assertEquals(
                List.of(
                        ProviderVerificationStatus.SUBMITTED,
                        ProviderVerificationStatus.UNDER_REVIEW,
                        ProviderVerificationStatus.RESUBMISSION_REQUESTED
                ),
                result.stream()
                        .map(AdminVerificationReviewQueueItemResponse::status)
                        .toList()
        );

        // The queue must request approved verifications too,
        // so approved providers remain visible after approval.
        verify(providerVerificationRepository)
                .findAllByStatusInOrderBySubmittedAtAsc(
                        List.of(
                                ProviderVerificationStatus.SUBMITTED,
                                ProviderVerificationStatus.UNDER_REVIEW,
                                ProviderVerificationStatus.RESUBMISSION_REQUESTED,
                                ProviderVerificationStatus.APPROVED
                        )
                );
    }

    @Test
    void reviewQueueIncludesProviderEmailCategoryIdsAndDocumentCount() {
        ProviderVerification verification = verification(
                "provider-1",
                ProviderVerificationStatus.SUBMITTED
        );

        ProviderProfile profile = profile("provider-1");
        profile.setCategoryIds(List.of("category-1", "category-2"));

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification));

        when(providerProfileRepository.findById("provider-1"))
                .thenReturn(Optional.of(profile));

        when(userInternalService.getContactById("user-provider-1"))
                .thenReturn(new UserInternalService.UserContact(
                        "user-provider-1",
                        "Test Provider",
                        "provider@example.com",
                        UserStatus.ACTIVE
                ));

        when(verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc("provider-1"))
                .thenReturn(List.of(
                        new VerificationDocument(),
                        new VerificationDocument()
                ));

        AdminVerificationReviewQueueItemResponse result =
                service.getReviewQueue().get(0);

        assertEquals("provider-1", result.providerId());
        assertEquals("Test Provider", result.displayName());
        assertEquals("provider@example.com", result.email());
        assertEquals(ProviderType.INDIVIDUAL, result.providerType());
        assertEquals(
                List.of("category-1", "category-2"),
                result.categoryIds()
        );
        assertEquals(2, result.documentCount());
    }

    @Test
    void reviewQueueHandlesMissingProviderProfileWithoutExposingData() {
        ProviderVerification verification = verification(
                "provider-1",
                ProviderVerificationStatus.RESUBMISSION_REQUESTED
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification));

        when(providerProfileRepository.findById("provider-1"))
                .thenReturn(Optional.empty());

        when(verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc("provider-1"))
                .thenReturn(List.of());

        AdminVerificationReviewQueueItemResponse result =
                service.getReviewQueue().get(0);

        assertEquals("provider-1", result.providerId());
        assertEquals(
                "Provider profile unavailable",
                result.displayName()
        );
        assertNull(result.email());
        assertNull(result.providerType());
        assertTrue(result.categoryIds().isEmpty());

        verifyNoInteractions(userInternalService);
    }

    private ProviderVerification verification(
            String providerId,
            ProviderVerificationStatus status
    ) {
        ProviderVerification verification = new ProviderVerification();

        verification.setId("verification-" + providerId);
        verification.setProviderId(providerId);
        verification.setStatus(status);
        verification.setSubmittedAt(
                Instant.parse("2026-10-21T08:00:00Z")
        );

        return verification;
    }

    private ProviderProfile profile(String providerId) {
        ProviderProfile profile = new ProviderProfile();

        profile.setId(providerId);
        profile.setUserId("user-" + providerId);
        profile.setDisplayName("Test Provider");
        profile.setProviderType(ProviderType.INDIVIDUAL);
        profile.setDistrict("Colombo");
        profile.setCity("Maharagama");

        return profile;
    }
}
