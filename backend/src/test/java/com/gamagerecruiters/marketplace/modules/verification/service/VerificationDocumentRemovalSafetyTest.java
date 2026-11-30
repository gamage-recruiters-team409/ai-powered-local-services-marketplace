package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;
import com.gamagerecruiters.marketplace.modules.verification.filestorage.VerificationFileStorageService;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

/** F1 regression: no valid MongoDB evidence may point to an already deleted file. */
@ExtendWith(MockitoExtension.class)
class VerificationDocumentRemovalSafetyTest {

    private static final String USER_ID = "provider-user-1";
    private static final String PROVIDER_ID = "provider-profile-1";
    private static final String DOCUMENT_ID = "document-1";
    private static final String RESERVATION = "reservation-1";
    private static final String STORAGE_KEY = "private-public-id-1";

    @Mock private ProviderProfileRepository profiles;
    @Mock private VerificationDocumentRepository documents;
    @Mock private VerificationAtomicUpdates coordination;
    @Mock private VerificationFileStorageService storage;

    private VerificationDocumentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new VerificationDocumentServiceImpl(profiles, documents, coordination, storage);
        UserPrincipal principal = new UserPrincipal(USER_ID, "provider@test.com", Role.PROVIDER);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        service.shutdownLeaseHeartbeatExecutor();
    }

    private void eligibleDraft() {
        ProviderProfile profile = new ProviderProfile();
        profile.setId(PROVIDER_ID);
        profile.setUserId(USER_ID);
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(profile));

        VerificationDocument document = new VerificationDocument();
        document.setId(DOCUMENT_ID);
        document.setProviderId(PROVIDER_ID);
        document.setStorageKey(STORAGE_KEY);
        document.setUploadedAt(Instant.parse("2026-11-29T08:00:00Z"));
        when(documents.findByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID))
                .thenReturn(Optional.of(document));

        when(coordination.reserveDocumentUpload(eq(PROVIDER_ID), any(Instant.class)))
                .thenReturn(RESERVATION);
        when(coordination.canRemoveUnsubmittedDocument(eq(PROVIDER_ID), eq(DOCUMENT_ID), any(Instant.class)))
                .thenReturn(true);
        when(coordination.renewDocumentUploadReservation(
                eq(PROVIDER_ID), eq(RESERVATION), any(Instant.class)))
                .thenReturn(true);
    }

    @Test
    void databaseDeletionFailureDoesNotDeletePrivateStorage() {
        eligibleDraft();
        when(documents.deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID))
                .thenThrow(new IllegalStateException("MongoDB unavailable"));

        assertThrows(IllegalStateException.class, () -> service.removeMyDocument(DOCUMENT_ID));

        verify(storage, never()).delete(any());
        verify(coordination).releaseDocumentUpload(PROVIDER_ID, RESERVATION);
    }

    @Test
    void missingOrChangedDatabaseRecordDoesNotDeletePrivateStorage() {
        eligibleDraft();
        when(documents.deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID)).thenReturn(0L);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class, () -> service.removeMyDocument(DOCUMENT_ID));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(storage, never()).delete(any());
        verify(coordination).releaseDocumentUpload(PROVIDER_ID, RESERVATION);
    }

    @Test
    void storageDeletionFailureLeavesNoValidDatabaseEvidence() {
        eligibleDraft();
        when(documents.deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID)).thenReturn(1L);
        org.mockito.Mockito.doThrow(new IllegalStateException("Cloudinary unavailable"))
                .when(storage).delete(STORAGE_KEY);

        assertDoesNotThrow(() -> service.removeMyDocument(DOCUMENT_ID));

        InOrder sequence = inOrder(documents, storage);
        sequence.verify(documents).deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID);
        sequence.verify(storage).delete(STORAGE_KEY);
        verify(coordination).releaseDocumentUpload(PROVIDER_ID, RESERVATION);
    }

    @Test
    void successfulRemovalDeletesDatabaseBeforePrivateFile() {
        eligibleDraft();
        when(documents.deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID)).thenReturn(1L);

        service.removeMyDocument(DOCUMENT_ID);

        InOrder sequence = inOrder(documents, storage);
        sequence.verify(documents).deleteByIdAndProviderId(DOCUMENT_ID, PROVIDER_ID);
        sequence.verify(storage).delete(STORAGE_KEY);
        verify(coordination).releaseDocumentUpload(PROVIDER_ID, RESERVATION);
    }
}
