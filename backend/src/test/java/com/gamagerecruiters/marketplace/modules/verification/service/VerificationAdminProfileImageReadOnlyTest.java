package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationDetailResponse;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;
import com.gamagerecruiters.marketplace.modules.verification.filestorage.VerificationFileStorageService;

@ExtendWith(MockitoExtension.class)
class VerificationAdminProfileImageReadOnlyTest {

    @Mock private ProviderVerificationRepository providerVerificationRepository;
    @Mock private VerificationDocumentRepository verificationDocumentRepository;
    @Mock private ProviderProfileRepository providerProfileRepository;
    @Mock private VerificationFileStorageService verificationFileStorageService;
    @Mock private VerificationAtomicUpdates verificationAtomicUpdates;

    @InjectMocks private VerificationAdminServiceImpl service;

    @Test
    void caseDetailsReturnSavedProviderProfilePhotoWithoutUpdatingIt() {
        String providerId = "provider-123";
        String photoUrl = "https://res.cloudinary.com/example/image/upload/photo.jpg";

        ProviderVerification verification = new ProviderVerification();
        verification.setId("verification-123");
        verification.setProviderId(providerId);

        ProviderProfile profile = org.mockito.Mockito.mock(ProviderProfile.class);
        when(profile.getProfileImageUrl()).thenReturn(photoUrl);
        when(providerVerificationRepository.findByProviderId(providerId))
                .thenReturn(Optional.of(verification));
        when(providerProfileRepository.findById(providerId))
                .thenReturn(Optional.of(profile));
        when(verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc(providerId))
                .thenReturn(List.of());

        var response = service.getVerificationDetails(providerId);

        assertEquals(photoUrl, response.profileImageUrl());
        assertEquals(providerId, response.providerId());
        verify(providerProfileRepository, never()).save(any());
    }

    @Test
    void originalResponseConstructorRemainsSupported() {
        var response = new AdminVerificationDetailResponse(
                    "provider-1", "verification-1", "Provider", null,
                    null, null, null, null, null, null, null, null,
                    List.of()
                );

        assertNull(response.profileImageUrl());
    }
}
