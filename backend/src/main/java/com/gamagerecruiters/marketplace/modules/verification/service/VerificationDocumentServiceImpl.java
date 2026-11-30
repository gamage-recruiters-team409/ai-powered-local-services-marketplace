package com.gamagerecruiters.marketplace.modules.verification.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.DisposableBean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentStatus;
import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentType;
import com.gamagerecruiters.marketplace.modules.verification.dto.VerificationDocumentResponse;
import com.gamagerecruiters.marketplace.modules.verification.dto.VerificationDocumentAccessResponse;
import com.gamagerecruiters.marketplace.modules.verification.filestorage.StoredVerificationFile;
import com.gamagerecruiters.marketplace.modules.verification.filestorage.VerificationFileStorageService;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;

@Service
public class VerificationDocumentServiceImpl
        implements VerificationDocumentService, DisposableBean {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(VerificationDocumentServiceImpl.class);

    private static final Duration HEARTBEAT_INTERVAL =
            Duration.ofMinutes(1);
    private static final Duration DOCUMENT_ACCESS_TTL = Duration.ofMinutes(5);
    private static final ZoneId MARKETPLACE_ZONE = ZoneId.of("Asia/Colombo");

    private final ProviderProfileRepository providerProfileRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final VerificationAtomicUpdates verificationAtomicUpdates;
    private final VerificationFileStorageService verificationFileStorageService;

    // Daemon threads renew active leases while Cloudinary is processing an upload.
    private final ScheduledExecutorService leaseHeartbeatExecutor =
            Executors.newScheduledThreadPool(
                    2,
                    new ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable runnable) {
                            Thread thread = new Thread(
                                    runnable,
                                    "verification-upload-lease-heartbeat"
                            );
                            thread.setDaemon(true);
                            return thread;
                        }
                    }
            );

    public VerificationDocumentServiceImpl(
            ProviderProfileRepository providerProfileRepository,
            VerificationDocumentRepository verificationDocumentRepository,
            VerificationAtomicUpdates verificationAtomicUpdates,
            VerificationFileStorageService verificationFileStorageService
    ) {
        this.providerProfileRepository = providerProfileRepository;
        this.verificationDocumentRepository = verificationDocumentRepository;
        this.verificationAtomicUpdates = verificationAtomicUpdates;
        this.verificationFileStorageService = verificationFileStorageService;
    }

    @Override
    public VerificationDocumentResponse uploadMyDocument(
            VerificationDocumentType documentType,
            LocalDate issueDate,
            LocalDate expiryDate,
            MultipartFile file
    ) {
        return uploadMyDocument(documentType, issueDate, expiryDate, null, file);
    }

    @Override
    public VerificationDocumentResponse uploadMyDocument(
            VerificationDocumentType documentType,
            LocalDate issueDate,
            LocalDate expiryDate,
            String documentName,
            MultipartFile file
    ) {
        ProviderProfile providerProfile = requireCurrentProviderProfile();
        String providerId = providerProfile.getId();

        validateDocumentMetadata(documentType, issueDate, expiryDate, documentName);

        // Reserve before Cloudinary. Submission/review cannot pass this reservation.
        String reservationId =
                verificationAtomicUpdates.reserveDocumentUpload(
                        providerId,
                        Instant.now()
                );

        StoredVerificationFile storedFile = null;
        VerificationDocument savedDocument;
        RuntimeException operationFailure = null;

        AtomicBoolean reservationLost = new AtomicBoolean(false);
        ScheduledFuture<?> heartbeatTask = null;

        try {
            heartbeatTask = startLeaseHeartbeat(
                    providerId,
                    reservationId,
                    reservationLost
            );

            storedFile = verificationFileStorageService.upload(providerId, file);

            // Validate and extend the lease immediately before MongoDB persistence.
            // If recovery already removed the reservation, do not persist the file.
            if (reservationLost.get()
                    || !verificationAtomicUpdates.renewDocumentUploadReservation(
                            providerId,
                            reservationId,
                            Instant.now()
                    )) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "The document upload reservation expired. Please upload the document again"
                );
            }

            VerificationDocument document = new VerificationDocument();
            document.setProviderId(providerId);
            document.setDocumentType(documentType);
            document.setStorageKey(storedFile.publicId());
            document.setAssetId(storedFile.assetId());
            document.setResourceType(storedFile.resourceType());
            document.setDeliveryType(storedFile.deliveryType());
            document.setFormat(storedFile.format());
            document.setBytes(storedFile.bytes() == null ? 0L : storedFile.bytes());
            document.setOriginalFileName(storedFile.originalFileName());
            document.setDocumentName(documentName == null ? null : documentName.trim());
            document.setIssueDate(issueDate);
            document.setExpiryDate(expiryDate);
            document.setStatus(VerificationDocumentStatus.SUBMITTED);

            Instant now = Instant.now();
            document.setUploadedAt(now);
            document.setUpdatedAt(now);

            savedDocument = verificationDocumentRepository.save(document);
        } catch (RuntimeException exception) {
            operationFailure = exception;

            if (storedFile != null) {
                try {
                    verificationFileStorageService.delete(storedFile.publicId());
                } catch (RuntimeException cleanupException) {
                    exception.addSuppressed(cleanupException);
                }
            }

            throw exception;
        } finally {
            if (heartbeatTask != null) {
                heartbeatTask.cancel(false);
            }

            try {
                verificationAtomicUpdates.releaseDocumentUpload(
                        providerId,
                        reservationId
                );
            } catch (RuntimeException releaseException) {
                if (operationFailure != null) {
                    operationFailure.addSuppressed(releaseException);
                } else {
                    throw releaseException;
                }
            }
        }

        return toResponse(savedDocument);
    }

    private ScheduledFuture<?> startLeaseHeartbeat(
            String providerId,
            String reservationId,
            AtomicBoolean reservationLost
    ) {
        return leaseHeartbeatExecutor.scheduleAtFixedRate(
                () -> {
                    if (reservationLost.get()) {
                        return;
                    }

                    try {
                        boolean renewed =
                                verificationAtomicUpdates
                                        .renewDocumentUploadReservation(
                                                providerId,
                                                reservationId,
                                                Instant.now()
                                        );

                        if (!renewed) {
                            reservationLost.set(true);
                        }
                    } catch (RuntimeException exception) {
                        // A transient heartbeat failure is retried at the next
                        // interval. The five-minute lease provides retry time.
                        LOGGER.warn(
                                "Unable to renew verification upload lease for provider {}",
                                providerId,
                                exception
                        );
                    }
                },
                HEARTBEAT_INTERVAL.toMillis(),
                HEARTBEAT_INTERVAL.toMillis(),
                TimeUnit.MILLISECONDS
        );
    }

    @Override
    public void destroy() {
        shutdownLeaseHeartbeatExecutor();
    }

    public void shutdownLeaseHeartbeatExecutor() {
        leaseHeartbeatExecutor.shutdownNow();
    }

    @Override
    public List<VerificationDocumentResponse> getMyDocuments() {
        ProviderProfile providerProfile = requireCurrentProviderProfile();

        return verificationDocumentRepository
                .findAllByProviderIdOrderByUploadedAtDesc(providerProfile.getId())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    public VerificationDocumentAccessResponse getMyDocumentAccess(String documentId) {
        ProviderProfile provider = requireCurrentProviderProfile();
        VerificationDocument document = verificationDocumentRepository
                .findByIdAndProviderId(documentId, provider.getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "VERIFICATION_DOCUMENT_NOT_FOUND", "Verification document not found"
                ));
        Instant expiresAt = Instant.now().plus(DOCUMENT_ACCESS_TTL);
        String url = verificationFileStorageService.generateTemporaryAccessUrl(
                document.getStorageKey(), document.getFormat(),
                document.getResourceType(), document.getDeliveryType(), expiresAt
        );
        return new VerificationDocumentAccessResponse(
                document.getId(), document.getOriginalFileName(),
                document.getFormat(), url, expiresAt
        );
    }

    @Override
    public void removeMyDocument(String documentId) {
        ProviderProfile provider = requireCurrentProviderProfile();
        String providerId = provider.getId();
        // Reuse the existing concurrency gate. A pending submission or review
        // cannot pass a held reservation, and non-editable statuses cannot reserve.
        String reservationId = verificationAtomicUpdates.reserveDocumentUpload(
                providerId, Instant.now()
        );
        AtomicBoolean reservationLost = new AtomicBoolean(false);
        ScheduledFuture<?> heartbeatTask = null;
        RuntimeException operationFailure = null;
        try {
            heartbeatTask = startLeaseHeartbeat(providerId, reservationId, reservationLost);
            VerificationDocument document = verificationDocumentRepository
                    .findByIdAndProviderId(documentId, providerId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "VERIFICATION_DOCUMENT_NOT_FOUND", "Verification document not found"
                    ));
            if (!verificationAtomicUpdates.canRemoveUnsubmittedDocument(
                    providerId, documentId, document.getUploadedAt()
            )) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Submitted verification documents cannot be removed. Upload updated evidence instead"
                );
            }
            // Keep the reservation active through the storage and database changes.
            if (reservationLost.get() || !verificationAtomicUpdates
                    .renewDocumentUploadReservation(providerId, reservationId, Instant.now())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Document removal reservation expired. Please retry"
                );
            }
            // F1: Delete the provider-scoped MongoDB record BEFORE the private
            // Cloudinary asset. If MongoDB fails, the stored document remains
            // intact, so the provider never sees a valid record pointing to
            // a file that was already destroyed.
            long deleted = verificationDocumentRepository.deleteByIdAndProviderId(
                    documentId, providerId
            );
            if (deleted != 1L) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Document changed during removal. Refresh and retry"
                );
            }

            // MongoDB removal is complete. A Cloudinary outage can leave an
            // orphaned PRIVATE asset (requiring cleanup), but cannot leave a
            // broken record in verification evidence or future submissions.
            try {
                verificationFileStorageService.delete(document.getStorageKey());
            } catch (RuntimeException cleanupFailure) {
                LOGGER.error(
                        "Private verification file cleanup failed after database deletion. "
                                + "Manual cleanup required for storage key {} (provider {}, document {})",
                        document.getStorageKey(),
                        providerId,
                        documentId,
                        cleanupFailure
                );
            }
        } catch (RuntimeException exception) {
            operationFailure = exception;
            throw exception;
        } finally {
            if (heartbeatTask != null) heartbeatTask.cancel(false);
            try {
                verificationAtomicUpdates.releaseDocumentUpload(providerId, reservationId);
            } catch (RuntimeException releaseFailure) {
                if (operationFailure != null) operationFailure.addSuppressed(releaseFailure);
                else throw releaseFailure;
            }
        }
    }

    private ProviderProfile requireCurrentProviderProfile() {
        String userId = CurrentUser.getUserId();

        if (userId == null) {
            throw new AccessDeniedException("Authentication required");
        }

        return providerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PROVIDER_PROFILE_NOT_FOUND",
                        "Provider profile not found"
                ));
    }

    private void validateDocumentMetadata(
            VerificationDocumentType documentType,
            LocalDate issueDate,
            LocalDate expiryDate,
            String documentName
    ) {
        if (documentType == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification document type is required"
            );
        }

        if (documentName != null && !documentName.isBlank()) {
            if (documentType != VerificationDocumentType.CERTIFICATE
                    || documentName.trim().length() > 100) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Certificate name must be 1 to 100 characters and is only used for certificates");
            }
        }
        if (documentType != VerificationDocumentType.ID) {
            if (issueDate == null || expiryDate == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Issue date and expiry date are required for this document type");
            }
            LocalDate today = LocalDate.now(MARKETPLACE_ZONE);
            if (issueDate.isAfter(today)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Issue date cannot be in the future");
            }
            if (!expiryDate.isAfter(today)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The expiry date must be later than today");
            }
        }
        if (issueDate != null && expiryDate != null
                && expiryDate.isBefore(issueDate)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Expiry date cannot be before issue date"
            );
        }
    }

    private VerificationDocumentResponse toResponse(
            VerificationDocument document
    ) {
        return new VerificationDocumentResponse(
                document.getId(),
                document.getDocumentType(),
                document.getOriginalFileName(),
                document.getDocumentName(),
                document.getFormat(),
                document.getBytes(),
                document.getIssueDate(),
                document.getExpiryDate(),
                document.getStatus(),
                document.getUploadedAt()
        );
    }
}
