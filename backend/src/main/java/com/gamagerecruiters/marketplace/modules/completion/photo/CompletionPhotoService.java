package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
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
 * S02 completion photos (FR-COMP-002): the provider uploads up to the photo limit while the service is IN_PROGRESS,
 * then sends the returned references with mark-completed.
 *
 * <ul>
 *   <li>Upload: only the booking's provider, booking IN_PROGRESS and not yet marked completed; JPEG, PNG or WEBP
 *       checked by content; at most 5 MB; at most {@value #MAX_UPLOADS_PER_BOOKING} uploads per booking.</li>
 *   <li>Mark completed: every reference must have been uploaded for that booking by that provider, so no outside
 *       link or another booking's photo can be attached.</li>
 *   <li>Reading: references become private links that expire after {@link #LINK_LIFETIME}.</li>
 * </ul>
 */
@Service
public class CompletionPhotoService implements CompletionPhotos {

    static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;
    /** 5 can be attached; a few extra uploads allow a retry after a failed submit. */
    static final int MAX_UPLOADS_PER_BOOKING = 10;
    static final Duration LINK_LIFETIME = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(CompletionPhotoService.class);

    private final BookingFacade bookingFacade;
    private final ServiceCompletionRepository completionRepository;
    private final MongoTemplate mongoTemplate;
    private final CompletionPhotoStorage storage;
    private final Clock clock;

    @Autowired
    public CompletionPhotoService(BookingFacade bookingFacade, ServiceCompletionRepository completionRepository,
                                  MongoTemplate mongoTemplate, CompletionPhotoStorage storage) {
        this(bookingFacade, completionRepository, mongoTemplate, storage, Clock.systemUTC());
    }

    CompletionPhotoService(BookingFacade bookingFacade, ServiceCompletionRepository completionRepository,
                           MongoTemplate mongoTemplate, CompletionPhotoStorage storage, Clock clock) {
        this.bookingFacade = bookingFacade;
        this.completionRepository = completionRepository;
        this.mongoTemplate = mongoTemplate;
        this.storage = storage;
        this.clock = clock;
    }

    public CompletionPhotoResponse upload(String bookingId, String providerId, MultipartFile file) {
        BookingParticipants booking = bookingFacade.getBookingParticipants(bookingId);
        if (providerId == null || !providerId.equals(booking.providerId())) {
            throw new AccessDeniedException("Access denied: only the booking's provider can add completion photos");
        }
        if (booking.status() != BookingStatus.IN_PROGRESS) {
            throw new ResourceConflictException("COMPLETION_PHOTO_NOT_ALLOWED",
                    "Photos can only be added while the service is in progress");
        }
        ServiceCompletion completion = completionRepository.findByBookingId(bookingId).orElse(null);
        if (completion == null || completion.getMarkedCompletedAt() != null) {
            throw new ResourceConflictException("COMPLETION_PHOTO_NOT_ALLOWED",
                    "Photos can only be added while the service is in progress");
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
        long uploaded = mongoTemplate.count(new Query(Criteria.where("bookingId").is(bookingId)), CompletionPhotoUpload.class);
        if (uploaded >= MAX_UPLOADS_PER_BOOKING) {
            throw new ResourceConflictException("COMPLETION_PHOTO_LIMIT_REACHED",
                    "No more photos can be added to this booking");
        }
        if (!storage.isAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_STORAGE_UNAVAILABLE",
                    "Photo upload is not available right now. You can mark the service completed without photos");
        }

        CompletionPhotoStorage.StoredPhoto stored;
        try {
            stored = storage.store(bookingId, content, type);
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "COMPLETION_PHOTO_UPLOAD_FAILED",
                    "The photo could not be uploaded. Please try again");
        }

        Instant now = clock.instant();
        CompletionPhotoUpload record = new CompletionPhotoUpload();
        record.setId(stored.publicId());
        record.setBookingId(bookingId);
        record.setProviderId(providerId);
        record.setFormat(stored.format());
        record.setSizeBytes(content.length);
        record.setUploadedAt(now);
        mongoTemplate.insert(record);
        log.info("event=COMPLETION_PHOTO_UPLOADED bookingId={} photoRef={}", bookingId, stored.publicId());

        Instant expiresAt = now.plus(LINK_LIFETIME);
        return new CompletionPhotoResponse(stored.publicId(),
                storage.signedUrl(stored.publicId(), stored.format(), expiresAt), expiresAt);
    }

    @Override
    public void requireUploaded(String bookingId, String providerId, List<String> photoRefs) {
        if (photoRefs == null || photoRefs.isEmpty()) {
            return;
        }
        List<String> distinct = List.copyOf(new LinkedHashSet<>(photoRefs));
        long known = mongoTemplate.count(new Query(Criteria.where("_id").in(distinct)
                .and("bookingId").is(bookingId).and("providerId").is(providerId)), CompletionPhotoUpload.class);
        if (known != distinct.size() || distinct.size() != photoRefs.size()) {
            throw badRequest("INVALID_COMPLETION_PHOTO",
                    "Some photos were not uploaded for this booking. Please add them again");
        }
    }

    @Override
    public List<String> links(String bookingId, List<String> photoRefs) {
        if (photoRefs == null || photoRefs.isEmpty()) {
            return List.of();
        }
        Map<String, CompletionPhotoUpload> uploads = mongoTemplate.find(new Query(Criteria.where("_id").in(photoRefs)
                        .and("bookingId").is(bookingId)), CompletionPhotoUpload.class).stream()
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

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }
}
