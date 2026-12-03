package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentType;
import com.gamagerecruiters.marketplace.modules.verification.filestorage.VerificationFileStorageService;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

@ExtendWith(MockitoExtension.class)
class VerificationAdminLegacyProviderResolutionTest {

    private static final String LEGACY_PROVIDER_ID = "provider-user-10";
    private static final String PROFILE_DOCUMENT_ID = "mongo-profile-10";

    @Mock private ProviderVerificationRepository providerVerificationRepository;
    @Mock private ProviderProfileRepository providerProfileRepository;
    @Mock private VerificationDocumentRepository verificationDocumentRepository;
    @Mock private VerificationFileStorageService verificationFileStorageService;
    @Mock private VerificationAtomicUpdates verificationAtomicUpdates;
    @Mock private UserInternalService userInternalService;

    private VerificationReviewQueueService reviewQueueService;
    private VerificationAdminServiceImpl adminService;

    @BeforeEach
    void setUp() {
        reviewQueueService = new VerificationReviewQueueService(
                providerVerificationRepository,
                providerProfileRepository,
                verificationDocumentRepository,
                userInternalService
        );
        adminService = new VerificationAdminServiceImpl(
                providerVerificationRepository,
                verificationDocumentRepository,
                providerProfileRepository,
                verificationFileStorageService,
                verificationAtomicUpdates,
                userInternalService
        );
    }

    @Test
    void legacyProviderShownInQueueCanOpenCaseWithMatchingDocumentsAndEmail() {
        ProviderVerification verification = verification(LEGACY_PROVIDER_ID);
        ProviderProfile profile = profile(PROFILE_DOCUMENT_ID, LEGACY_PROVIDER_ID);
        VerificationDocument document = document("document-10", LEGACY_PROVIDER_ID);

        when(providerVerificationRepository.findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of(verification));
        when(providerProfileRepository.findAllById(List.of(LEGACY_PROVIDER_ID)))
                .thenReturn(List.of());
        when(providerProfileRepository.findAllByUserIdIn(List.of(LEGACY_PROVIDER_ID)))
                .thenReturn(List.of(profile));
        // Review queue uses the WP01 batch contract; case details retain
        // the existing single-user lookup.
        when(userInternalService.getContactsByIds(Set.of(LEGACY_PROVIDER_ID)))
                .thenReturn(Map.of(LEGACY_PROVIDER_ID,
                        new UserInternalService.UserContact(
                                LEGACY_PROVIDER_ID, "Legacy Provider",
                                "legacy@example.com", UserStatus.ACTIVE
                        )));
        when(userInternalService.getContactById(LEGACY_PROVIDER_ID))
                .thenReturn(new UserInternalService.UserContact(
                        LEGACY_PROVIDER_ID, "Legacy Provider",
                        "legacy@example.com", UserStatus.ACTIVE
                ));

        var queueItem = reviewQueueService.getReviewQueue().get(0);
        assertEquals(LEGACY_PROVIDER_ID, queueItem.providerId());
        assertEquals("Legacy Provider", queueItem.displayName());
        assertEquals("legacy@example.com", queueItem.email());

        when(providerVerificationRepository.findByProviderId(LEGACY_PROVIDER_ID))
                .thenReturn(Optional.of(verification));
        when(providerProfileRepository.findById(LEGACY_PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(providerProfileRepository.findByUserId(LEGACY_PROVIDER_ID))
                .thenReturn(Optional.of(profile));
        when(verificationDocumentRepository.findAllByProviderIdOrderByUploadedAtDesc(
                LEGACY_PROVIDER_ID
        )).thenReturn(List.of(document));

        var detail = adminService.getVerificationDetails(queueItem.providerId());
        assertEquals(LEGACY_PROVIDER_ID, detail.providerId());
        assertEquals("verification-10", detail.verificationId());
        assertEquals("Legacy Provider", detail.displayName());
        assertEquals("legacy@example.com", detail.email());
        assertEquals("https://example.com/provider.jpg", detail.profileImageUrl());
        assertEquals(1, detail.documents().size());
        assertEquals("document-10", detail.documents().get(0).getId());
        verify(verificationDocumentRepository)
                .findAllByProviderIdOrderByUploadedAtDesc(LEGACY_PROVIDER_ID);
        verify(providerProfileRepository, never()).save(any());
        verifyNoInteractions(verificationAtomicUpdates);
    }

    @Test
    void canonicalProfileDocumentIdTakesPrecedenceOverUserIdFallback() {
        String providerId = "mongo-profile-21";
        ProviderProfile canonical = profile(providerId, "provider-user-21");

        when(providerVerificationRepository.findByProviderId(providerId))
                .thenReturn(Optional.of(verification(providerId)));
        when(providerProfileRepository.findById(providerId))
                .thenReturn(Optional.of(canonical));
        when(verificationDocumentRepository.findAllByProviderIdOrderByUploadedAtDesc(providerId))
                .thenReturn(List.of());

        var detail = adminService.getVerificationDetails(providerId);
        assertEquals(providerId, detail.providerId());
        assertEquals("Legacy Provider", detail.displayName());
        verify(providerProfileRepository, never()).findByUserId(anyString());
    }

    @Test
    void missingProfileAfterBothLookupsStillReturnsNotFound() {
        String providerId = "provider-user-missing";
        when(providerVerificationRepository.findByProviderId(providerId))
                .thenReturn(Optional.of(verification(providerId)));
        when(providerProfileRepository.findById(providerId))
                .thenReturn(Optional.empty());
        when(providerProfileRepository.findByUserId(providerId))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> adminService.getVerificationDetails(providerId));
        verify(providerProfileRepository).findById(providerId);
        verify(providerProfileRepository).findByUserId(providerId);
        verifyNoInteractions(verificationDocumentRepository);
    }

    @Test
    void missingVerificationCannotBeOpenedThroughProfileFallback() {
        String providerId = "provider-user-not-submitted";
        when(providerVerificationRepository.findByProviderId(providerId))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> adminService.getVerificationDetails(providerId));
        verifyNoInteractions(providerProfileRepository, verificationDocumentRepository);
    }

    private ProviderVerification verification(String providerId) {
        ProviderVerification verification = new ProviderVerification();
        verification.setId("verification-10");
        verification.setProviderId(providerId);
        verification.setStatus(ProviderVerificationStatus.SUBMITTED);
        verification.setSubmittedAt(Instant.parse("2026-12-01T08:00:00Z"));
        return verification;
    }

    private ProviderProfile profile(String documentId, String userId) {
        ProviderProfile profile = new ProviderProfile();
        profile.setId(documentId);
        profile.setUserId(userId);
        profile.setDisplayName("Legacy Provider");
        profile.setProfileImageUrl("https://example.com/provider.jpg");
        return profile;
    }

    private VerificationDocument document(String documentId, String providerId) {
        VerificationDocument document = new VerificationDocument();
        document.setId(documentId);
        document.setProviderId(providerId);
        document.setDocumentType(VerificationDocumentType.ID);
        document.setOriginalFileName("identity.pdf");
        document.setFormat("pdf");
        document.setBytes(100L);
        document.setUploadedAt(Instant.parse("2026-12-01T08:00:00Z"));
        return document;
    }
}
