
package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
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
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationReviewQueueItemResponse;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository.ProviderDocumentCount;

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

        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(
                        profile("provider-1"),
                        profile("provider-2"),
                        profile("provider-3")
                ));

        when(userInternalService.getContactById(anyString()))
                .thenAnswer(invocation -> {
                    String userId = invocation.getArgument(0);

                    return contact(userId);
                });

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

        verify(providerVerificationRepository)
                .findAllByStatusInOrderBySubmittedAtAsc(
                        List.of(
                                ProviderVerificationStatus.SUBMITTED,
                                ProviderVerificationStatus.UNDER_REVIEW,
                                ProviderVerificationStatus.RESUBMISSION_REQUESTED,
                                ProviderVerificationStatus.APPROVED,
                                ProviderVerificationStatus.REJECTED
                        )
                );

        verify(providerProfileRepository).findAllById(
                List.of("provider-1", "provider-2", "provider-3")
        );

        verify(verificationDocumentRepository)
                .countGroupedByProviderIds(
                        List.of("provider-1", "provider-2", "provider-3")
                );

        verify(providerProfileRepository, never())
                .findById(anyString());

        verify(verificationDocumentRepository, never())
                .countByProviderId(anyString());
    }

    @Test
    void reviewQueueIncludesProviderEmailCategoryIdsAndDocumentCount() {

        ProviderVerification verification = verification(
                "provider-1",
                ProviderVerificationStatus.SUBMITTED
        );

        ProviderProfile profile = profile("provider-1");

        profile.setCategoryIds(
                List.of("category-1", "category-2")
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification));

        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile));

        when(userInternalService.getContactById("user-provider-1"))
                .thenReturn(new UserInternalService.UserContact(
                        "user-provider-1",
                        "Test Provider",
                        "provider@example.com",
                        UserStatus.ACTIVE
                ));

        when(verificationDocumentRepository
                .countGroupedByProviderIds(any()))
                .thenReturn(List.of(
                        countRow("provider-1", 2)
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

        assertEquals(2L, result.documentCount());

        verify(verificationDocumentRepository)
                .countGroupedByProviderIds(
                        List.of("provider-1")
                );

        verify(verificationDocumentRepository, never())
                .countByProviderId(anyString());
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
        assertEquals(0L, result.documentCount());

        verify(providerProfileRepository)
                .findAllById(List.of("provider-1"));

        verify(providerProfileRepository)
                .findAllByUserIdIn(List.of("provider-1"));

        verifyNoInteractions(userInternalService);
    }

    @Test
    void reviewQueueResolvesProviderUserIdWhenProfileDocumentIdDiffers() {

        ProviderVerification verification = verification(
                "provider-user-10",
                ProviderVerificationStatus.SUBMITTED
        );

        ProviderProfile profile = profile("mongo-profile-10");
        profile.setUserId("provider-user-10");
        profile.setDisplayName("Legacy Provider");

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification));

        when(providerProfileRepository.findAllByUserIdIn(any()))
                .thenReturn(List.of(profile));

        when(userInternalService.getContactById("provider-user-10"))
                .thenReturn(contact("provider-user-10"));

        AdminVerificationReviewQueueItemResponse result =
                service.getReviewQueue().get(0);

        assertEquals("provider-user-10", result.providerId());
        assertEquals("Legacy Provider", result.displayName());

        assertEquals(
                "provider-user-10@example.com",
                result.email()
        );

        verify(providerProfileRepository)
                .findAllByUserIdIn(
                        List.of("provider-user-10")
                );
    }

    @Test
    void reviewQueueCountsMultipleProvidersUsingOneGroupedQuery() {

        ProviderVerification first = verification(
                "provider-1",
                ProviderVerificationStatus.APPROVED
        );

        ProviderVerification second = verification(
                "provider-2",
                ProviderVerificationStatus.UNDER_REVIEW
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(first, second));

        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(
                        profile("provider-1"),
                        profile("provider-2")
                ));

        when(verificationDocumentRepository
                .countGroupedByProviderIds(any()))
                .thenReturn(List.of(
                        countRow("provider-1", 4)
                ));

        when(userInternalService.getContactById(anyString()))
                .thenAnswer(invocation ->
                        contact(invocation.getArgument(0))
                );

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());

        assertEquals(
                ProviderVerificationStatus.APPROVED,
                result.get(0).status()
        );

        assertEquals(4L, result.get(0).documentCount());

        // Providers without stored documents must show zero.
        assertEquals(0L, result.get(1).documentCount());

        verify(verificationDocumentRepository, times(1))
                .countGroupedByProviderIds(
                        List.of("provider-1", "provider-2")
                );

        verify(verificationDocumentRepository, never())
                .countByProviderId(anyString());
    }

    @Test
    void reviewQueueCachesDuplicateEmailLookupWithinRequest() {

        ProviderVerification first = verification(
                "provider-1",
                ProviderVerificationStatus.SUBMITTED
        );

        ProviderVerification second = verification(
                "provider-1",
                ProviderVerificationStatus.UNDER_REVIEW
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(first, second));

        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile("provider-1")));

        when(userInternalService.getContactById("user-provider-1"))
                .thenReturn(contact("user-provider-1"));

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());

        verify(userInternalService, times(1))
                .getContactById("user-provider-1");

        verify(providerProfileRepository, times(1))
                .findAllById(List.of("provider-1"));

        verify(verificationDocumentRepository, times(1))
                .countGroupedByProviderIds(
                        List.of("provider-1")
                );
    }

    @Test
    void emptyReviewQueueDoesNotRequestProfilesOrDocuments() {

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of());

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertTrue(result.isEmpty());

        verifyNoInteractions(
                providerProfileRepository,
                verificationDocumentRepository,
                userInternalService
        );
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

    private ProviderDocumentCount countRow(
            String providerId,
            long count
    ) {
        return new ProviderDocumentCount(
                providerId,
                count
        );
    }

    private UserInternalService.UserContact contact(
            String userId
    ) {
        return new UserInternalService.UserContact(
                userId,
                "Test Provider",
                userId + "@example.com",
                UserStatus.ACTIVE
        );
    }
}
