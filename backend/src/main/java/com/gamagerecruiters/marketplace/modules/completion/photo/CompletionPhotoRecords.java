package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;

/**
 * MongoDB steps of a completion photo upload. Every step is one conditional single-document update, so it is safe
 * with concurrent requests and several backend instances, and no transaction is held open while the photo is sent
 * to storage.
 *
 * <p>The upload limit and the "only before mark-completed" rule live on the booking's {@code service_completions}
 * document ({@code photoSlots}, {@code photoIds}) – the same document mark-completed changes – so MongoDB serializes
 * an upload against mark-completed.
 */
@Component
public class CompletionPhotoRecords {

    /** Result of {@link #reserveSlot}. */
    public enum Reservation {
        RESERVED,
        LIMIT_REACHED,
        NOT_ALLOWED,
        /** The upload ID was already revoked by cleanup (F3-R3): it can never reserve a slot again. */
        REVOKED
    }

    /** Result of {@link #finalizeReady} (PR #89 F3-R2): idempotent, so a lost race is never mistaken for a discard. */
    public enum Finalization {
        /** This call moved the upload from PENDING to READY. */
        READY,
        /** Another request (a same-key retry or the cleanup job) finalized it first – still valid. */
        ALREADY_READY,
        /** Discarded or missing – not usable. */
        DISCARDED
    }

    /**
     * Result of {@link #revokeSlot} (PR #89 F3-R1, F3-R3). Revoking is the fence between cleanup and the upload
     * request: in one atomic update on the completion document, the upload ID is recorded in {@code photoRevoked} and
     * its slot removed – only while it is not attached. Reserving a slot and attaching both require the ID not to be
     * revoked, so after a revoke the upload can never reserve, re-reserve or attach (even if its request was paused
     * before {@link #reserveSlot}), and an ATTACHED upload is never revoked.
     */
    public enum Revocation {
        /** The slot was removed now: the upload can no longer be attached, so its asset may be deleted. */
        REVOKED,
        /** The upload is attached (mark-completed may use it): it must be kept. */
        ATTACHED,
        /** No slot and not attached (released earlier or no completion): it cannot be attached any more. */
        ABSENT
    }

    private final MongoTemplate mongoTemplate;

    public CompletionPhotoRecords(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    // ------------------------------------------------------------------ upload records

    public Optional<CompletionPhotoUpload> findByKey(String bookingId, String providerId, String uploadKey) {
        return Optional.ofNullable(mongoTemplate.findOne(new Query(Criteria.where("bookingId").is(bookingId)
                .and("providerId").is(providerId)
                .and("uploadKey").is(uploadKey)), CompletionPhotoUpload.class));
    }

    /** False when another request already uses the same upload key (unique index). */
    public boolean insertPending(CompletionPhotoUpload record) {
        try {
            mongoTemplate.insert(record);
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    /**
     * PENDING -> READY, idempotent (F3-R2). Call only for an attached upload. When the update changes nothing, the
     * stored status decides: READY means another request already finalized it (still valid); anything else is
     * DISCARDED.
     */
    public Finalization finalizeReady(String uploadId, Instant now) {
        boolean moved = mongoTemplate.updateFirst(pending(uploadId), new Update()
                        .set("status", CompletionPhotoUploadStatus.READY)
                        .set("uploadedAt", now)
                        .set("updatedAt", now)
                        .unset("cleanupAfter")
                        .unset("revokedAt"),
                CompletionPhotoUpload.class).getModifiedCount() == 1;
        if (moved) {
            return Finalization.READY;
        }
        CompletionPhotoUpload current = mongoTemplate.findById(uploadId, CompletionPhotoUpload.class);
        return current != null && current.getStatus() == CompletionPhotoUploadStatus.READY
                ? Finalization.ALREADY_READY
                : Finalization.DISCARDED;
    }

    /** PENDING -> DISCARDED; the upload key is removed so the same file can be uploaded again later. */
    public boolean markDiscarded(String uploadId, Instant now) {
        return mongoTemplate.updateFirst(pending(uploadId), new Update()
                        .set("status", CompletionPhotoUploadStatus.DISCARDED)
                        .set("updatedAt", now)
                        .unset("uploadKey")
                        .unset("cleanupAfter"),
                CompletionPhotoUpload.class).getModifiedCount() == 1;
    }

    /**
     * The slot is revoked and the asset deleted once; the upload stays PENDING until {@code recheckAt}, when the
     * cleanup job deletes again in case a slow storage call created the asset afterwards (F3-R1, late completion).
     * The upload key is removed, so the client can upload the same file again at once.
     */
    public void markRevoked(String uploadId, Instant now, Instant recheckAt) {
        mongoTemplate.updateFirst(pending(uploadId), new Update()
                        .set("revokedAt", now)
                        .set("cleanupAfter", recheckAt)
                        .set("updatedAt", now)
                        .unset("uploadKey"),
                CompletionPhotoUpload.class);
    }

    /** Leaves a PENDING upload to the cleanup job from {@code at} (after a failed or unknown outcome). */
    public void scheduleCleanup(String uploadId, Instant at, Instant now) {
        mongoTemplate.updateFirst(pending(uploadId), new Update()
                        .set("cleanupAfter", at)
                        .set("updatedAt", now),
                CompletionPhotoUpload.class);
    }

    /**
     * Cleanup job: takes a due PENDING upload for {@code leaseUntil} (another instance cannot take it meanwhile).
     * Returns the record as it was before, or empty when it is not due any more.
     */
    public Optional<CompletionPhotoUpload> claimForCleanup(String uploadId, Instant now, Instant leaseUntil) {
        Query query = new Query(Criteria.where("_id").is(uploadId)
                .and("status").is(CompletionPhotoUploadStatus.PENDING)
                .and("cleanupAfter").lte(now));
        return Optional.ofNullable(mongoTemplate.findAndModify(query, new Update()
                        .set("cleanupAfter", leaseUntil)
                        .set("updatedAt", now)
                        .inc("cleanupAttempts", 1),
                CompletionPhotoUpload.class));
    }

    public List<CompletionPhotoUpload> findDueForCleanup(Instant now, int limit) {
        Query query = new Query(Criteria.where("status").is(CompletionPhotoUploadStatus.PENDING)
                .and("cleanupAfter").lte(now))
                .with(Sort.by(Sort.Direction.ASC, "cleanupAfter"))
                .limit(limit);
        return mongoTemplate.find(query, CompletionPhotoUpload.class);
    }

    /** Uploads of the booking with the given references that were not discarded (for links). */
    public List<CompletionPhotoUpload> findKept(String bookingId, Collection<String> uploadIds) {
        return mongoTemplate.find(new Query(Criteria.where("_id").in(uploadIds)
                .and("bookingId").is(bookingId)
                .and("status").ne(CompletionPhotoUploadStatus.DISCARDED)), CompletionPhotoUpload.class);
    }

    // ------------------------------------------------------------------ completion document

    /**
     * Reserves one upload slot before the photo is sent to storage: started, not marked completed, no issue raised
     * and fewer than {@code maxSlots} slots taken. One atomic update, so concurrent uploads cannot pass the limit.
     */
    public Reservation reserveSlot(String bookingId, String uploadId, int maxSlots, Instant now) {
        Query query = new Query(eligible(bookingId)
                .and("photoSlots." + (maxSlots - 1)).exists(false)
                .and("photoRevoked").ne(uploadId));
        boolean reserved = mongoTemplate.updateFirst(query, new Update()
                        .push("photoSlots", uploadId)
                        .set("updatedAt", now),
                ServiceCompletion.class).getModifiedCount() == 1;
        if (reserved) {
            return Reservation.RESERVED;
        }
        if (mongoTemplate.exists(new Query(Criteria.where("bookingId").is(bookingId)
                .and("photoRevoked").is(uploadId)), ServiceCompletion.class)) {
            return Reservation.REVOKED;
        }
        boolean stillEligible = mongoTemplate.exists(new Query(eligible(bookingId)), ServiceCompletion.class);
        return stillEligible ? Reservation.LIMIT_REACHED : Reservation.NOT_ALLOWED;
    }

    /**
     * Makes a stored upload attachable – only while the service is still not marked completed and no issue was
     * raised. False when the completion moved on during the upload (the photo must then be discarded).
     */
    public boolean attach(String bookingId, String uploadId, Instant now) {
        Query query = new Query(eligible(bookingId).and("photoSlots").is(uploadId).and("photoRevoked").ne(uploadId));
        return mongoTemplate.updateFirst(query, new Update()
                        .addToSet("photoIds", uploadId)
                        .set("updatedAt", now),
                ServiceCompletion.class).getMatchedCount() == 1;
    }

    /** True when the upload is attachable (the completion lists it). */
    public boolean isAttached(String bookingId, String uploadId) {
        return mongoTemplate.exists(new Query(Criteria.where("bookingId").is(bookingId)
                .and("photoIds").is(uploadId)), ServiceCompletion.class);
    }

    /** True while photos can still be added (started, not marked completed, no issue raised). */
    public boolean isEligible(String bookingId) {
        return mongoTemplate.exists(new Query(eligible(bookingId)), ServiceCompletion.class);
    }

    /**
     * Revokes the upload only if it is not attached – one atomic update, the fence against reserve and attach
     * (F3-R1, F3-R3): records the ID in {@code photoRevoked} (so a paused request can never reserve it later) and
     * removes its slot if it has one (which also frees it for the upload limit). An attached upload is never touched.
     */
    public Revocation revokeSlot(String bookingId, String uploadId) {
        boolean revoked = mongoTemplate.updateFirst(new Query(Criteria.where("bookingId").is(bookingId)
                        .and("photoIds").ne(uploadId)),
                new Update().addToSet("photoRevoked", uploadId).pull("photoSlots", uploadId),
                ServiceCompletion.class).getModifiedCount() == 1;
        if (revoked) {
            return Revocation.REVOKED;
        }
        return isAttached(bookingId, uploadId) ? Revocation.ATTACHED : Revocation.ABSENT;
    }

    /** The attachable uploads of the booking (empty when there is no completion). */
    public List<String> attachedIds(String bookingId) {
        Query query = new Query(Criteria.where("bookingId").is(bookingId));
        query.fields().include("photoIds");
        ServiceCompletion completion = mongoTemplate.findOne(query, ServiceCompletion.class);
        return completion == null || completion.getPhotoIds() == null ? List.of() : completion.getPhotoIds();
    }

    private static Criteria eligible(String bookingId) {
        return Criteria.where("bookingId").is(bookingId)
                .and("startedAt").ne(null)
                .and("markedCompletedAt").is(null)
                .and("issueRaisedAt").is(null);
    }

    private static Query pending(String uploadId) {
        return new Query(Criteria.where("_id").is(uploadId).and("status").is(CompletionPhotoUploadStatus.PENDING));
    }
}
