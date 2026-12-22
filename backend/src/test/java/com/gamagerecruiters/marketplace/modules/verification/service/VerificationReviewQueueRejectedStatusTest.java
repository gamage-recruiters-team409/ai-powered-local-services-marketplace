package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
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
class VerificationReviewQueueRejectedStatusTest {

    @Mock private ProviderVerificationRepository providerVerificationRepository;
    @Mock private ProviderProfileRepository providerProfileRepository;
    @Mock private VerificationDocumentRepository verificationDocumentRepository;
    @Mock private UserInternalService userInternalService;

    @InjectMocks private VerificationReviewQueueService service;

    @Test
    void reviewQueueQueriesRejectedCasesWithoutChangingExistingStatuses() {
        when(providerVerificationRepository
                .findAllByStatusInOrderBySubmittedAtAsc(any()))
                .thenReturn(List.of());

        assertEquals(List.of(), service.getReviewQueue());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<ProviderVerificationStatus>> captor =
                ArgumentCaptor.forClass(java.util.Collection.class);

        verify(providerVerificationRepository)
                .findAllByStatusInOrderBySubmittedAtAsc(captor.capture());

        assertEquals(List.of(
                ProviderVerificationStatus.SUBMITTED,
                ProviderVerificationStatus.UNDER_REVIEW,
                ProviderVerificationStatus.RESUBMISSION_REQUESTED,
                ProviderVerificationStatus.APPROVED,
                ProviderVerificationStatus.REJECTED
        ), List.copyOf(captor.getValue()));
    }
}
