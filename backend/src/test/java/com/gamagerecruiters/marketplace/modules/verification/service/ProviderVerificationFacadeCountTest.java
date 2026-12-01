
package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;

@ExtendWith(MockitoExtension.class)
class ProviderVerificationFacadeCountTest {

    @Mock
    private ProviderProfileRepository providerProfileRepository;

    @Mock
    private ProviderVerificationRepository providerVerificationRepository;

    @InjectMocks
    private ProviderVerificationFacadeImpl facade;

    @Test
    void countsOnlyApprovedVerificationRecords() {

        when(providerVerificationRepository.countByStatus(
                ProviderVerificationStatus.APPROVED
        )).thenReturn(7L);

        long result = facade.countApprovedProviders();

        assertEquals(7L, result);

        verify(providerVerificationRepository).countByStatus(
                ProviderVerificationStatus.APPROVED
        );

        verifyNoInteractions(providerProfileRepository);
    }

    @Test
    void returnsZeroWhenThereAreNoApprovedProviders() {

        when(providerVerificationRepository.countByStatus(
                ProviderVerificationStatus.APPROVED
        )).thenReturn(0L);

        long result = facade.countApprovedProviders();

        assertEquals(0L, result);

        verify(providerVerificationRepository).countByStatus(
                ProviderVerificationStatus.APPROVED
        );

        verifyNoInteractions(providerProfileRepository);
    }
}
