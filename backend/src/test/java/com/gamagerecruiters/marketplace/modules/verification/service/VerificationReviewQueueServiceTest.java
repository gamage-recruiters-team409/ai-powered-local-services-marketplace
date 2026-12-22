
package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.util.Map;
import java.util.Set;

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

        when(userInternalService.getContactsByIds(any()))
                .thenAnswer(invocation -> {
                    Set<String> userIds = invocation.getArgument(0);
                    return userIds.stream().collect(
                            java.util.stream.Collectors.toMap(
                                    id -> id,
                                    this::contact
                            )
                    );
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

        verify(userInternalService, times(1)).getContactsByIds(
                Set.of("user-provider-1", "user-provider-2", "user-provider-3")
        );
        verify(userInternalService, never()).getContactById(anyString());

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

        when(userInternalService.getContactsByIds(
                Set.of("user-provider-1")
        )).thenReturn(Map.of(
                "user-provider-1",
                new UserInternalService.UserContact(
                        "user-provider-1",
                        "Test Provider",
                        "provider@example.com",
                        UserStatus.ACTIVE
                )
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

        when(userInternalService.getContactsByIds(
                Set.of("provider-user-10")
        )).thenReturn(Map.of(
                "provider-user-10", contact("provider-user-10")
        ));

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

        when(userInternalService.getContactsByIds(any()))
                .thenReturn(Map.of(
                        "user-provider-1", contact("user-provider-1"),
                        "user-provider-2", contact("user-provider-2")
                ));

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

        verify(userInternalService, times(1)).getContactsByIds(
                Set.of("user-provider-1", "user-provider-2")
        );
        verify(userInternalService, never()).getContactById(anyString());

        verify(verificationDocumentRepository, never())
                .countByProviderId(anyString());
    }

    @Test
    void reviewQueueBatchesDuplicateEmailLookupWithinRequest() {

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

        when(userInternalService.getContactsByIds(
                Set.of("user-provider-1")
        )).thenReturn(Map.of(
                "user-provider-1", contact("user-provider-1")
        ));

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());

        assertEquals("user-provider-1@example.com", result.get(0).email());
        assertEquals("user-provider-1@example.com", result.get(1).email());

        verify(userInternalService, times(1))
                .getContactsByIds(Set.of("user-provider-1"));
        verify(userInternalService, never()).getContactById(anyString());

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

    @Test
    void reviewQueueKeepsProvidersMissingFromBatchContactMap() {
        ProviderVerification first = verification(
                "provider-1", ProviderVerificationStatus.SUBMITTED
        );
        ProviderVerification second = verification(
                "provider-2", ProviderVerificationStatus.REJECTED
        );

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(first, second));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(
                        profile("provider-1"), profile("provider-2")
                ));

        // Kalana's requirement: the second user is absent, not mapped to null.
        when(userInternalService.getContactsByIds(any()))
                .thenReturn(Map.of(
                        "user-provider-1", contact("user-provider-1")
                ));

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());
        assertEquals("user-provider-1@example.com", result.get(0).email());
        assertEquals("provider-2", result.get(1).providerId());
        assertEquals(ProviderVerificationStatus.REJECTED, result.get(1).status());
        assertEquals("Test Provider", result.get(1).displayName());
        assertNull(result.get(1).email());

        verify(userInternalService, times(1)).getContactsByIds(
                Set.of("user-provider-1", "user-provider-2")
        );
        verify(userInternalService, never()).getContactById(anyString());
    }

    @Test
    void reviewQueueKeepsProviderWhenAllBatchContactsAreMissing() {
        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification(
                        "provider-1", ProviderVerificationStatus.SUBMITTED
                )));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile("provider-1")));
        when(userInternalService.getContactsByIds(any()))
                .thenReturn(Map.of());

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(1, result.size());
        assertEquals("provider-1", result.get(0).providerId());
        assertNull(result.get(0).email());
        verify(userInternalService, times(1)).getContactsByIds(
                Set.of("user-provider-1")
        );
    }

    @Test
    void reviewQueueSkipsContactLookupForBlankOrNullProviderUserIds() {
        ProviderProfile nullUser = profile("provider-1");
        nullUser.setUserId(null);
        ProviderProfile blankUser = profile("provider-2");
        blankUser.setUserId("  ");

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(
                        verification("provider-1", ProviderVerificationStatus.SUBMITTED),
                        verification("provider-2", ProviderVerificationStatus.APPROVED)
                ));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(nullUser, blankUser));

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());
        assertNull(result.get(0).email());
        assertNull(result.get(1).email());
        verifyNoInteractions(userInternalService);
    }

    @Test
    void reviewQueueBatchesMultipleProfilesSharingSameUserId() {
        ProviderProfile firstProfile = profile("provider-1");
        firstProfile.setUserId("shared-user");
        ProviderProfile secondProfile = profile("provider-2");
        secondProfile.setUserId("shared-user");

        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(
                        verification("provider-1", ProviderVerificationStatus.SUBMITTED),
                        verification("provider-2", ProviderVerificationStatus.UNDER_REVIEW)
                ));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(firstProfile, secondProfile));
        when(userInternalService.getContactsByIds(any()))
                .thenReturn(Map.of("shared-user", contact("shared-user")));

        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();

        assertEquals(2, result.size());
        assertEquals("shared-user@example.com", result.get(0).email());
        assertEquals("shared-user@example.com", result.get(1).email());
        verify(userInternalService, times(1)).getContactsByIds(Set.of("shared-user"));
        verify(userInternalService, never()).getContactById(anyString());
    }

    @Test
    void reviewQueuePropagatesUnexpectedAuthBatchFailures() {
        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification(
                        "provider-1", ProviderVerificationStatus.SUBMITTED
                )));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile("provider-1")));
        when(userInternalService.getContactsByIds(any()))
                .thenThrow(new IllegalStateException("Auth unavailable"));

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> service.getReviewQueue()
        );
        assertEquals("Auth unavailable", thrown.getMessage());
        verify(userInternalService, never()).getContactById(anyString());
    }

    @Test
    void reviewQueueToleratesNullResultFromLegacyBatchMocks() {
        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification(
                        "provider-1", ProviderVerificationStatus.SUBMITTED
                )));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile("provider-1")));
        // An unstubbed Mockito method returns null; production WP01 returns Map.of().
        List<AdminVerificationReviewQueueItemResponse> result =
                service.getReviewQueue();
        assertEquals(1, result.size());
        assertNull(result.get(0).email());
        verify(userInternalService, times(1)).getContactsByIds(Set.of("user-provider-1"));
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
