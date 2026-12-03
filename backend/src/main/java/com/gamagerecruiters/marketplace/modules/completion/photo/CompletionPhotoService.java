package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionPhotos;

/**
 * S02 completion photos (FR-COMP-002): the provider uploads photos while the service is IN_PROGRESS, then sends the
 * returned references with mark-completed.
 *
 * <p>One upload, in order (PR #89 F1–F3):
 * <ol>
 *   <li>Checks: the booking's provider, booking IN_PROGRESS, not marked completed; JPEG, PNG or WEBP by content,
 *       at most 5 MB.</li>
 *   <li>A PENDING record with a reference chosen here ({@code completion/<bookingId>/<uuid>}) and the client's
 *       optional upload key. A retry with the same key returns the same photo (no second asset, no second slot).</li>
 *   <li>A slot is reserved atomically on the completion document – at most {@value #MAX_UPLOADS_PER_BOOKING} per
 *       booking, also with concurrent requests and several instances (F1).</li>
 *   <li>The photo is sent to storage (no database transaction is open meanwhile).</li>
 *   <li>The upload is attached atomically, only if the service is still not marked completed and no issue was raised
 *       (F2). If the completion moved on, the photo is deleted, the slot released and 409 returned.</li>
 *   <li>READY, and a preview link (a link failure does not fail the upload; the reference is still returned).</li>
 * </ol>
 * A failure after step 2 deletes what may have been stored and releases the slot. When that cannot be confirmed –
 * or the outcome of a step is unknown – the record stays PENDING and {@link #cleanUp} resolves it later; an asset
 * that was attached is never deleted (F3).
 *
 * <p>Re-review (F3-R1, F3-R2, F3-R3): disposal always revokes the upload first, in one atomic update that succeeds
 * only if it is not attached, recording its ID as revoked; reserving a slot and attaching both refuse a revoked ID.
 * So cleanup is mutually exclusive with reserve and attach – also for a request paused before reserving – an attached
 * photo is never deleted, and a revoked upload can never be attached. Because a slow storage call may still create
 * the asset after it was deleted, a revoked upload is deleted once more after {@link #LATE_UPLOAD_GRACE}. Finalizing
 * READY is idempotent: a lost race with a same-key retry or the cleanup job is "already READY", never a discard.
 */
@Service
public class CompletionPhotoService implements CompletionPhotos {

    static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;
    /** 5 can be attached; a few extra uploads allow replacing photos. Retries with the same upload key are free. */
    static final int MAX_UPLOADS_PER_BOOKING = 10;
    static final Duration LINK_LIFETIME = Duration.ofHours(1);
    /** A PENDING upload older than this is treated as abandoned by the cleanup job. */
    static final Duration PENDING_LEASE = Duration.ofMinutes(15);
    /** After a revoke-and-delete, the asset is deleted once more after this time, in case a slow upload created it late. */
    static final Duration LATE_UPLOAD_GRACE = Duration.ofMinutes(15);
    static final Duration CLEANUP_FIRST_RETRY = Duration.ofMinutes(10);
    static final Duration CLEANUP_MAX_RETRY = Duration.ofHours(6);
    static final String REFERENCE_PREFIX = "completion/";

    private static final Pattern UPLOAD_KEY = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Logger log = LoggerFactory.getLogger(CompletionPhotoService.class);

    private final BookingFacade bookingFacade;
    private final ServiceCompletionRepository completionRepository;
    private final CompletionPhotoRecords records;
    private final CompletionPhotoStorage storage;
    private final Clock clock;

    @Autowired
    public CompletionPhotoService(BookingFacade bookingFacade, ServiceCompletionRepository completionRepository,
                                  CompletionPhotoRecords records, CompletionPhotoStorage storage) {
        this(bookingFacade, completionRepository, records, storage, Clock.systemUTC());
    }

    CompletionPhotoService(BookingFacade bookingFacade, ServiceCompletionRepository completionRepository,
                           CompletionPhotoRecords records, CompletionPhotoStorage storage, Clock clock) {
        this.bookingFacade = bookingFacade;
        this.completionRepository = completionRepository;
        this.records = records;
        this.storage = storage;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ upload

    public CompletionPhotoResponse upload(String bookingId, String providerId, String uploadKey, MultipartFile file) {
        BookingParticipants booking = bookingFacade.getBookingParticipants(bookingId);
        if (providerId == null || !providerId.equals(booking.providerId())) {
            throw new AccessDeniedException("Access denied: only the booking's provider can add completion photos");
        }
        if (booking.status() != BookingStatus.IN_PROGRESS) {
            throw notAllowed();
        }
        ServiceCompletion completion = completionRepository.findByBookingId(bookingId).orElse(null);
        if (completion == null || completion.getMarkedCompletedAt() != null || completion.getIssueRaisedAt() != null) {
            throw notAllowed();
        }
        String key = normalizeKey(uploadKey);
        if (key != null) {
            Optional<CompletionPhotoUpload> earlier = records.findByKey(bookingId, providerId, key);
            if (earlier.isPresent()) {
                return replay(earlier.get());
            }
        }
        if (file == null || file.isEmpty()) {
            throw badRequest("COMPLETION_PHOTO_REQUIRED", "Please choose a photo");
        }
        if (file.getSize() > MAX_PHOTO_BYTES) {
            throw badRequest("COMPLETION_PHOTO_TOO_LARGE", "A photo must not be larger than 5 MB");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw badRequest("COMPLETION_PHOTO_UNREADABLE", "The photo could not be read");
        }
        CompletionPhotoType type = CompletionPhotoType.detect(content)
                .orElseThrow(() -> badRequest("COMPLETION_PHOTO_TYPE_NOT_ALLOWED",
                        "Only JPG, PNG or WEBP photos can be added"));
        if (!storage.isAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_STORAGE_UNAVAILABLE",
                    "Photo upload is not available right now. You can mark the service completed without photos");
        }

        // 1. PENDING record first: from now on a partly finished upload can always be found and cleaned up
        Instant now = clock.instant();
        CompletionPhotoUpload record = new CompletionPhotoUpload();
        record.setId(REFERENCE_PREFIX + bookingId + "/" + UUID.randomUUID());
        record.setBookingId(bookingId);
        record.setProviderId(providerId);
        record.setUploadKey(key);
        record.setStatus(CompletionPhotoUploadStatus.PENDING);
        record.setFormat(type.format());
        record.setSizeBytes(content.length);
        record.setCreatedAt(now);
        record.setCleanupAfter(now.plus(PENDING_LEASE));
        record.setUpdatedAt(now);
        if (!records.insertPending(record)) {
            // The same upload key arrived twice at the same moment: answer like the earlier request
            if (key == null) {
                throw inProgress();
            }
            return records.findByKey(bookingId, providerId, key).map(this::replay)
                    .orElseThrow(CompletionPhotoService::inProgress);
        }
        String photoRef = record.getId();

        // 2. Atomic slot reservation (F1) – nothing is stored when the limit is reached
        CompletionPhotoRecords.Reservation reservation =
                records.reserveSlot(bookingId, photoRef, MAX_UPLOADS_PER_BOOKING, now);
        if (reservation == CompletionPhotoRecords.Reservation.REVOKED) {
            // Paused before reserving and cleanup revoked it meanwhile (F3-R3): nothing stored, simply discard it
            records.markDiscarded(photoRef, clock.instant());
            throw new ResourceConflictException("COMPLETION_PHOTO_UPLOAD_EXPIRED",
                    "The photo took too long to upload. Please add it again");
        }
        if (reservation != CompletionPhotoRecords.Reservation.RESERVED) {
            records.markDiscarded(photoRef, clock.instant());
            throw reservation == CompletionPhotoRecords.Reservation.LIMIT_REACHED
                    ? new ResourceConflictException("COMPLETION_PHOTO_LIMIT_REACHED",
                            "No more photos can be added to this booking")
                    : notAllowed();
        }

        // 3. Storage (no transaction open). A failure may still create the asset later, so it is deleted twice.
        try {
            storage.store(photoRef, content, type);
        } catch (RuntimeException ex) {
            dispose(record, "STORE_FAILED", true);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "COMPLETION_PHOTO_UPLOAD_FAILED",
                    "The photo could not be uploaded. Please try again");
        }

        // 4. Attach only while the service is still in progress (F2)
        boolean attached;
        try {
            attached = records.attach(bookingId, photoRef, clock.instant());
        } catch (RuntimeException ex) {
            // Unknown outcome: it may be attached already, so the asset is not deleted here (F3)
            log.warn("event=COMPLETION_PHOTO_ATTACH_UNKNOWN bookingId={} photoRef={} cause={}",
                    bookingId, photoRef, ex.getClass().getSimpleName());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_UPLOAD_PENDING",
                    "The photo is still being saved. Please try again in a moment");
        }
        if (!attached) {
            // The completion moved on, or the cleanup job revoked this slow upload (F3-R1): not attachable, so delete
            boolean expired = records.isEligible(bookingId);
            dispose(record, expired ? "SLOT_REVOKED" : "COMPLETION_MOVED_ON", false);
            if (expired) {
                throw new ResourceConflictException("COMPLETION_PHOTO_UPLOAD_EXPIRED",
                        "The photo took too long to upload. Please add it again");
            }
            throw notAllowed();
        }

        // 5. READY – idempotent (F3-R2). Attached is authoritative: a finalized or deferred READY never undoes it.
        CompletionPhotoRecords.Finalization finalization;
        try {
            finalization = records.finalizeReady(photoRef, clock.instant());
        } catch (RuntimeException ex) {
            // Attached already: the photo can be used; the cleanup job or a retry marks it READY later
            log.warn("event=COMPLETION_PHOTO_READY_DEFERRED bookingId={} photoRef={} cause={}",
                    bookingId, photoRef, ex.getClass().getSimpleName());
            finalization = CompletionPhotoRecords.Finalization.READY;
        }
        if (finalization == CompletionPhotoRecords.Finalization.DISCARDED) {
            // Cannot happen with the revoke fence (an attached upload is never discarded); never undo the attachment
            log.error("event=COMPLETION_PHOTO_FINALIZE_CONFLICT bookingId={} photoRef={}", bookingId, photoRef);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_UPLOAD_PENDING",
                    "The photo is still being saved. Please try again in a moment");
        }
        log.info("event=COMPLETION_PHOTO_UPLOADED bookingId={} photoRef={}", bookingId, photoRef);
        return response(photoRef, record.getFormat());
    }

    /** The answer for a retry with an upload key that was already used. */
    private CompletionPhotoResponse replay(CompletionPhotoUpload earlier) {
        if (earlier.getStatus() == CompletionPhotoUploadStatus.READY) {
            return response(earlier.getId(), earlier.getFormat());
        }
        if (earlier.getStatus() == CompletionPhotoUploadStatus.PENDING
                && records.isAttached(earlier.getBookingId(), earlier.getId())
                && records.finalizeReady(earlier.getId(), clock.instant())
                        != CompletionPhotoRecords.Finalization.DISCARDED) {
            // Attached, but READY was not saved yet (in flight or after a failure): finish it now (idempotent)
            return response(earlier.getId(), earlier.getFormat());
        }
        throw inProgress();
    }

    /** Reference plus a preview link; when the link cannot be made the upload still succeeds (url null). */
    private CompletionPhotoResponse response(String photoRef, String format) {
        Instant expiresAt = clock.instant().plus(LINK_LIFETIME);
        try {
            return new CompletionPhotoResponse(photoRef, storage.signedUrl(photoRef, format, expiresAt), expiresAt);
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_PHOTO_LINK_FAILED photoRef={} cause={}", photoRef, ex.getClass().getSimpleName());
            return new CompletionPhotoResponse(photoRef, null, null);
        }
    }

    // ------------------------------------------------------------------ cleanup (F3)

    /**
     * Disposes of an upload that must not be kept: revoke the slot first (atomic, only if not attached – after that
     * it can never be attached), then delete the asset. When the storage call itself failed, it may still create the
     * asset later, so the upload stays PENDING (revoked) and is deleted once more after {@link #LATE_UPLOAD_GRACE};
     * otherwise it is DISCARDED now. When a step fails, the cleanup job takes over. Never deletes an attached upload.
     */
    private void dispose(CompletionPhotoUpload record, String reason, boolean storageMayCompleteLater) {
        String photoRef = record.getId();
        try {
            if (records.revokeSlot(record.getBookingId(), photoRef) == CompletionPhotoRecords.Revocation.ATTACHED) {
                log.error("event=COMPLETION_PHOTO_DISPOSE_SKIPPED_ATTACHED bookingId={} photoRef={} reason={}",
                        record.getBookingId(), photoRef, reason);
                return;
            }
            storage.delete(photoRef);
            Instant now = clock.instant();
            if (storageMayCompleteLater) {
                records.markRevoked(photoRef, now, now.plus(LATE_UPLOAD_GRACE));
            } else {
                records.markDiscarded(photoRef, now);
            }
            log.info("event=COMPLETION_PHOTO_DISPOSED bookingId={} photoRef={} reason={}",
                    record.getBookingId(), photoRef, reason);
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_PHOTO_CLEANUP_DEFERRED bookingId={} photoRef={} reason={} cause={}",
                    record.getBookingId(), photoRef, reason, ex.getClass().getSimpleName());
            try {
                records.scheduleCleanup(photoRef, clock.instant(), clock.instant());
            } catch (RuntimeException ignored) {
                // cleanupAfter from the insert still applies (the lease)
            }
        }
    }

    /**
     * Resolves abandoned or failed PENDING uploads (called by {@link CompletionPhotoCleanupJob}). For each due upload
     * (claimed with a lease, so only one instance works on it):
     * <ol>
     *   <li>Revoke the slot atomically – only if not attached (F3-R1). If it is attached, it is finalized READY
     *       (idempotent) and never deleted.</li>
     *   <li>Delete the asset.</li>
     *   <li>First pass: keep it PENDING (revoked) and delete again after {@link #LATE_UPLOAD_GRACE}, in case a slow
     *       upload created the asset after this delete. Second pass: DISCARDED.</li>
     * </ol>
     * A failed delete is retried later (10 min, doubling, at most 6 h). Returns how many uploads were handled.
     */
    public int cleanUp(Instant now, int limit) {
        int resolved = 0;
        for (CompletionPhotoUpload due : records.findDueForCleanup(now, limit)) {
            Optional<CompletionPhotoUpload> claimed = records.claimForCleanup(due.getId(), now, now.plus(PENDING_LEASE));
            if (claimed.isEmpty()) {
                continue; // another instance took it, or it finished meanwhile
            }
            CompletionPhotoUpload upload = claimed.get();
            try {
                CompletionPhotoRecords.Revocation revocation = records.revokeSlot(upload.getBookingId(), upload.getId());
                if (revocation == CompletionPhotoRecords.Revocation.ATTACHED) {
                    records.finalizeReady(upload.getId(), now);
                    resolved++;
                    continue;
                }
                storage.delete(upload.getId());
                if (upload.getRevokedAt() == null) {
                    records.markRevoked(upload.getId(), now, now.plus(LATE_UPLOAD_GRACE));
                    log.info("event=COMPLETION_PHOTO_REVOKED bookingId={} photoRef={}", upload.getBookingId(), upload.getId());
                } else {
                    records.markDiscarded(upload.getId(), now);
                    log.info("event=COMPLETION_PHOTO_CLEANED bookingId={} photoRef={}", upload.getBookingId(), upload.getId());
                }
                resolved++;
            } catch (RuntimeException ex) {
                int attempts = upload.getCleanupAttempts() + 1;
                records.scheduleCleanup(upload.getId(), now.plus(retryDelay(attempts)), now);
                log.warn("event=COMPLETION_PHOTO_CLEANUP_FAILED bookingId={} photoRef={} attempts={} cause={}",
                        upload.getBookingId(), upload.getId(), attempts, ex.getClass().getSimpleName());
            }
        }
        return resolved;
    }

    static Duration retryDelay(int attempts) {
        Duration delay = CLEANUP_FIRST_RETRY;
        for (int i = 1; i < attempts && delay.compareTo(CLEANUP_MAX_RETRY) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(CLEANUP_MAX_RETRY) > 0 ? CLEANUP_MAX_RETRY : delay;
    }

    // ------------------------------------------------------------------ CompletionPhotos (mark-completed, reading)

    @Override
    public void requireUploaded(String bookingId, String providerId, List<String> photoRefs) {
        if (photoRefs == null || photoRefs.isEmpty()) {
            return;
        }
        boolean distinct = new LinkedHashSet<>(photoRefs).size() == photoRefs.size();
        if (!distinct || !new HashSet<>(records.attachedIds(bookingId)).containsAll(photoRefs)) {
            throw badRequest("INVALID_COMPLETION_PHOTO",
                    "Some photos were not uploaded for this booking. Please add them again");
        }
    }

    @Override
    public List<String> links(String bookingId, List<String> photoRefs) {
        if (photoRefs == null || photoRefs.isEmpty()) {
            return List.of();
        }
        Map<String, CompletionPhotoUpload> uploads = records.findKept(bookingId, photoRefs).stream()
                .collect(Collectors.toMap(CompletionPhotoUpload::getId, Function.identity()));
        Instant expiresAt = clock.instant().plus(LINK_LIFETIME);
        List<String> links = new ArrayList<>();
        for (String ref : photoRefs) {
            CompletionPhotoUpload upload = uploads.get(ref);
            if (upload == null) {
                continue; // not a stored photo of this booking: never shown
            }
            try {
                links.add(storage.signedUrl(upload.getId(), upload.getFormat(), expiresAt));
            } catch (RuntimeException ex) {
                log.warn("event=COMPLETION_PHOTO_LINK_FAILED bookingId={} photoRef={} cause={}",
                        bookingId, ref, ex.getClass().getSimpleName());
            }
        }
        return links;
    }

    // ------------------------------------------------------------------ helpers

    private static String normalizeKey(String uploadKey) {
        if (uploadKey == null || uploadKey.isBlank()) {
            return null;
        }
        String key = uploadKey.trim();
        if (!UPLOAD_KEY.matcher(key).matches()) {
            throw badRequest("INVALID_UPLOAD_KEY", "The upload key is not valid");
        }
        return key;
    }

    private static ResourceConflictException notAllowed() {
        return new ResourceConflictException("COMPLETION_PHOTO_NOT_ALLOWED",
                "Photos can only be added while the service is in progress");
    }

    private static ResourceConflictException inProgress() {
        return new ResourceConflictException("COMPLETION_PHOTO_UPLOAD_IN_PROGRESS",
                "This photo is still being uploaded. Please try again in a moment");
    }

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }
}
