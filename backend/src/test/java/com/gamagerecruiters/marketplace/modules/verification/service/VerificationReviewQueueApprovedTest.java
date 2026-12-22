package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

@ExtendWith(MockitoExtension.class)
class VerificationReviewQueueApprovedTest {

    @Mock
    private ProviderVerificationRepository providerVerificationRepository;

    @Mock
    private ProviderProfileRepository providerProfileRepository;

    @Mock
    private VerificationDocumentRepository verificationDocumentRepository;

    @Mock
    private UserInternalService userInternalService;

    @InjectMocks
    private VerificationReviewQueueService reviewQueueService;

    @Test
    void reviewQueueQueriesApprovedProvidersAlongsideActiveReviewCases() {
        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(anyList()))
                .thenReturn(List.of());

        reviewQueueService.getReviewQueue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ProviderVerificationStatus>> statusesCaptor =
                ArgumentCaptor.forClass(List.class);

        verify(providerVerificationRepository)
                .findAllByStatusInOrderBySubmittedAtAsc(statusesCaptor.capture());

        List<ProviderVerificationStatus> statuses = statusesCaptor.getValue();

        assertTrue(statuses.contains(ProviderVerificationStatus.SUBMITTED));
        assertTrue(statuses.contains(ProviderVerificationStatus.UNDER_REVIEW));
        assertTrue(statuses.contains(ProviderVerificationStatus.RESUBMISSION_REQUESTED));
        assertTrue(statuses.contains(ProviderVerificationStatus.APPROVED));
    }
}
