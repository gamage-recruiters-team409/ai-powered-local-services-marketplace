package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.dto.MarkCompletedRequest;
import com.gamagerecruiters.marketplace.modules.completion.dto.ServiceCompletionResponse;
import com.gamagerecruiters.marketplace.modules.completion.initializer.CompletionPhotoIndexInitializer;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.completion.service.ServiceCompletionService;

/**
 * Real MongoDB (replica set): completion photo uploads end to end, including the PR #89 corrections –
 * F1 the upload limit under concurrent requests, F2 an upload racing mark-completed, F3 partial failures between
 * storage and the database with cleanup, the same-key retries behind F4, and the re-review fixes: F3-R1 cleanup and
 * attach are mutually exclusive (latches force each interleaving), F3-R2 idempotent READY, F3-R3 a request paused
 * before reserving cannot reserve after cleanup revoked it. Cloudinary is replaced by a Mockito fake (real Cloudinary
 * is verified separately); the MongoDB steps are a spy, so failures can be injected.
 */
@SpringBootTest(properties = {
        "app.completion.auto-confirm.enabled=false",
        "app.completion.dispute-link.enabled=false",
        "app.completion.reminders.enabled=false",
        "app.completion.photo-cleanup.enabled=false"
})
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "true")
class CompletionPhotoIntegrationTest {

    private static final String CUSTOMER = "it-photo-customer";
    private static final String PROVIDER = "it-photo-provider";

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
    }

    @BeforeAll
    static void startContainer() {
        if (!mongoDBContainer.isRunning()) {
            mongoDBContainer.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (mongoDBContainer != null && mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private CompletionPhotoService photoService;

    @Autowired
    private ServiceCompletionService completionService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private ServiceCompletionRepository completionRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    /** Cloudinary is replaced: stores nothing, returns references and "signed" links. */
    @MockitoBean
    private CompletionPhotoStorage storage;

    /** The real MongoDB steps; single calls can be made to fail. */
    @MockitoSpyBean
    private CompletionPhotoRecords records;

    @BeforeEach
    void setUp() {
        completionRepository.deleteAll();
        bookingRepository.deleteAll();
        mongoTemplate.remove(new Query(), CompletionPhotoUpload.class);
        new CompletionPhotoIndexInitializer(mongoTemplate).initializeIndexes();
        when(storage.isAvailable()).thenReturn(true);
        when(storage.store(anyString(), any(), any())).thenAnswer(inv ->
                new CompletionPhotoStorage.StoredPhoto(inv.getArgument(0), "jpg"));
        when(storage.signedUrl(anyString(), anyString(), any())).thenAnswer(inv -> "https://signed/" + inv.getArgument(0));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@example.com", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private String inProgressBooking() {
        Instant now = Instant.now();
        Booking booking = new Booking();
        booking.setId("it-" + UUID.randomUUID());
        booking.setRef("BK-IT-" + UUID.randomUUID().toString().substring(0, 8));
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setListingId("it-listing");
        booking.setSlotStart(now.minus(Duration.ofHours(2)));
        booking.setSlotEnd(now.plus(Duration.ofHours(1)));
        booking.setStatus(BookingStatus.IN_PROGRESS);
        booking.getTimeline().add(new BookingStatusChange(BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS,
                now.minus(Duration.ofHours(1)), PROVIDER, null));
        booking.setCreatedAt(now.minus(Duration.ofDays(2)));
        booking.setUpdatedAt(now.minus(Duration.ofHours(1)));
        bookingRepository.save(booking);

        ServiceCompletion completion = new ServiceCompletion();
        completion.setBookingId(booking.getId());
        completion.setCustomerId(CUSTOMER);
        completion.setProviderId(PROVIDER);
        completion.setStartedAt(now.minus(Duration.ofHours(1)));
        completion.setCreatedAt(now.minus(Duration.ofHours(1)));
        completion.setUpdatedAt(now.minus(Duration.ofHours(1)));
        completionRepository.save(completion);
        return booking.getId();
    }

    /** Takes {@code count} upload slots of the booking (as if that many photos were uploaded earlier). */
    private void takeSlots(String bookingId, int count) {
        List<String> ids = IntStream.range(0, count).mapToObj(i -> "completion/" + bookingId + "/earlier-" + i).toList();
        mongoTemplate.updateFirst(new Query(Criteria.where("bookingId").is(bookingId)),
                new Update().set("photoSlots", ids).set("photoIds", ids), ServiceCompletion.class);
    }

    private ServiceCompletion completion(String bookingId) {
        return completionRepository.findByBookingId(bookingId).orElseThrow();
    }

    private CompletionPhotoUpload upload(String photoRef) {
        return mongoTemplate.findById(photoRef, CompletionPhotoUpload.class);
    }

    private List<CompletionPhotoUpload> uploadsOf(String bookingId) {
        return mongoTemplate.find(new Query(Criteria.where("bookingId").is(bookingId)), CompletionPhotoUpload.class);
    }

    private static MockMultipartFile photo() {
        return new MockMultipartFile("file", "kitchen.jpg", "image/jpeg", CompletionPhotoServiceTest.JPEG);
    }

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    private static String errorCode(Throwable error) {
        return assertInstanceOf(ApiException.class, error).getErrorCode();
    }

    private static Instant afterLease() {
        return Instant.now().plus(CompletionPhotoService.PENDING_LEASE).plusSeconds(60);
    }

    // ------------------------------------------------------------------ main flow

    @Test
    @DisplayName("Upload -> mark completed with the reference -> provider and customer get expiring links, never the raw reference")
    void uploadThenMarkCompleted() {
        String bookingId = inProgressBooking();
        signIn(PROVIDER, Role.PROVIDER);

        CompletionPhotoResponse uploaded = photoService.upload(bookingId, PROVIDER, key(), photo());
        assertEquals(CompletionPhotoUploadStatus.READY, upload(uploaded.photoRef()).getStatus());
        ServiceCompletionResponse marked = completionService.markCompleted(bookingId, PROVIDER,
                new MarkCompletedRequest("Cleaned the kitchen", List.of(uploaded.photoRef())));

        assertEquals(List.of("https://signed/" + uploaded.photoRef()), marked.photoUrls());
        assertEquals(List.of(uploaded.photoRef()), completion(bookingId).getPhotoUrls());
        assertEquals(BookingStatus.COMPLETION_PENDING, bookingRepository.findById(bookingId).orElseThrow().getStatus());

        signIn(CUSTOMER, Role.CUSTOMER);
        ServiceCompletionResponse customerView = completionService.getCompletion(bookingId, CUSTOMER);
        assertEquals(List.of("https://signed/" + uploaded.photoRef()), customerView.photoUrls());
    }

    @Test
    @DisplayName("An outside link or another booking's photo is rejected (400); the booking stays IN_PROGRESS")
    void foreignReferencesRejected() {
        String bookingId = inProgressBooking();
        String otherBooking = inProgressBooking();
        signIn(PROVIDER, Role.PROVIDER);
        CompletionPhotoResponse otherPhoto = photoService.upload(otherBooking, PROVIDER, null, photo());

        for (List<String> refs : List.of(List.of("https://evil.example/p.jpg"), List.of(otherPhoto.photoRef()))) {
            ApiException ex = assertThrows(ApiException.class,
                    () -> completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", refs)));
            assertEquals("INVALID_COMPLETION_PHOTO", ex.getErrorCode());
        }
        assertEquals(BookingStatus.IN_PROGRESS, bookingRepository.findById(bookingId).orElseThrow().getStatus());
        assertTrue(completion(bookingId).getPhotoUrls().isEmpty());
    }

    @Test
    @DisplayName("Mark completed without photos still works")
    void noPhotos() {
        String bookingId = inProgressBooking();
        signIn(PROVIDER, Role.PROVIDER);

        ServiceCompletionResponse marked = completionService.markCompleted(bookingId, PROVIDER,
                new MarkCompletedRequest("Done", List.of()));

        assertTrue(marked.photoUrls().isEmpty());
        assertEquals(BookingStatus.COMPLETION_PENDING, bookingRepository.findById(bookingId).orElseThrow().getStatus());
    }

    // ------------------------------------------------------------------ F1 upload limit

    @Test
    @DisplayName("F1: 9 uploads exist, 2 concurrent requests -> exactly one accepted, the other 409 LIMIT_REACHED; 10 slots, one asset")
    void lastSlotUnderConcurrency() throws Exception {
        String bookingId = inProgressBooking();
        takeSlots(bookingId, 9);

        List<Object> outcomes = runConcurrently(2, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));

        long accepted = outcomes.stream().filter(CompletionPhotoResponse.class::isInstance).count();
        List<String> rejected = outcomes.stream().filter(Throwable.class::isInstance)
                .map(error -> errorCode((Throwable) error)).toList();
        assertEquals(1, accepted);
        assertEquals(List.of("COMPLETION_PHOTO_LIMIT_REACHED"), rejected);
        assertEquals(10, completion(bookingId).getPhotoSlots().size());
        verify(storage, times(1)).store(anyString(), any(), any());
        assertEquals(1, uploadsOf(bookingId).stream()
                .filter(u -> u.getStatus() == CompletionPhotoUploadStatus.READY).count());
        assertEquals(1, uploadsOf(bookingId).stream()
                .filter(u -> u.getStatus() == CompletionPhotoUploadStatus.DISCARDED).count());
    }

    @Test
    @DisplayName("F1: 12 concurrent uploads on an empty booking -> exactly 10 accepted, never more than 10 slots")
    void limitNeverExceeded() throws Exception {
        String bookingId = inProgressBooking();

        List<Object> outcomes = runConcurrently(12, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));

        assertEquals(10, outcomes.stream().filter(CompletionPhotoResponse.class::isInstance).count());
        assertEquals(10, completion(bookingId).getPhotoSlots().size());
        assertEquals(10, completion(bookingId).getPhotoIds().size());
        verify(storage, times(10)).store(anyString(), any(), any());
    }

    // ------------------------------------------------------------------ F2 upload vs mark-completed

    @Test
    @DisplayName("F2: mark completed while a photo is being stored -> the upload ends 409, its asset is deleted, slot released; the booking stays COMPLETION_PENDING")
    void markCompletedDuringUpload() throws Exception {
        String bookingId = inProgressBooking();
        CountDownLatch storeStarted = new CountDownLatch(1);
        CountDownLatch releaseStore = new CountDownLatch(1);
        when(storage.store(anyString(), any(), any())).thenAnswer(inv -> {
            storeStarted.countDown();
            assertTrue(releaseStore.await(20, TimeUnit.SECONDS));
            return new CompletionPhotoStorage.StoredPhoto(inv.getArgument(0), "jpg");
        });

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CompletionPhotoResponse> pending = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key(), photo()));
            assertTrue(storeStarted.await(20, TimeUnit.SECONDS));

            signIn(PROVIDER, Role.PROVIDER);
            completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of()));
            releaseStore.countDown();

            Throwable failure = assertThrows(Exception.class, () -> pending.get(20, TimeUnit.SECONDS)).getCause();
            assertEquals("COMPLETION_PHOTO_NOT_ALLOWED", errorCode(failure));
        } finally {
            releaseStore.countDown();
            pool.shutdownNow();
        }

        CompletionPhotoUpload record = uploadsOf(bookingId).get(0);
        assertEquals(CompletionPhotoUploadStatus.DISCARDED, record.getStatus());
        verify(storage).delete(record.getId());
        ServiceCompletion completion = completion(bookingId);
        assertTrue(completion.getPhotoSlots().isEmpty());
        assertTrue(completion.getPhotoIds().isEmpty());
        assertTrue(completion.getPhotoUrls().isEmpty());
        assertEquals(BookingStatus.COMPLETION_PENDING, bookingRepository.findById(bookingId).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("F2: after mark completed a new upload is refused before anything is stored")
    void noUploadAfterMarkCompleted() {
        String bookingId = inProgressBooking();
        signIn(PROVIDER, Role.PROVIDER);
        completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of()));

        ApiException ex = assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));
        assertEquals("COMPLETION_PHOTO_NOT_ALLOWED", ex.getErrorCode());
        verify(storage, never()).store(anyString(), any(), any());
        assertTrue(uploadsOf(bookingId).isEmpty());
    }

    // ------------------------------------------------------------------ F3 partial failures

    /** Grace period after the first revoke-and-delete, plus a margin. */
    private static Instant afterGrace(Instant firstPass) {
        return firstPass.plus(CompletionPhotoService.LATE_UPLOAD_GRACE).plusSeconds(60);
    }

    @Test
    @DisplayName("F3: stored, then the database step fails -> asset kept for now; cleanup revokes the slot, deletes, deletes again after the grace period and discards")
    void databaseFailureAfterStorage() {
        String bookingId = inProgressBooking();
        doThrow(new DataAccessResourceFailureException("MongoDB down"))
                .when(records).attach(anyString(), anyString(), any());

        ApiException ex = assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));
        assertEquals("COMPLETION_PHOTO_UPLOAD_PENDING", ex.getErrorCode());
        CompletionPhotoUpload record = uploadsOf(bookingId).get(0);
        assertEquals(CompletionPhotoUploadStatus.PENDING, record.getStatus());
        verify(storage, never()).delete(anyString());

        Instant firstPass = afterLease();
        assertEquals(1, photoService.cleanUp(firstPass, 10));
        verify(storage, times(1)).delete(record.getId());
        CompletionPhotoUpload revoked = upload(record.getId());
        assertEquals(CompletionPhotoUploadStatus.PENDING, revoked.getStatus());
        assertTrue(revoked.getRevokedAt() != null);
        assertNull(revoked.getUploadKey());
        assertTrue(completion(bookingId).getPhotoSlots().isEmpty());

        assertEquals(1, photoService.cleanUp(afterGrace(firstPass), 10));
        verify(storage, times(2)).delete(record.getId());
        assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(record.getId()).getStatus());
        ApiException rejected = assertThrows(ApiException.class, () -> completionService.markCompleted(bookingId, PROVIDER,
                new MarkCompletedRequest("Done", List.of(record.getId()))));
        assertEquals("INVALID_COMPLETION_PHOTO", rejected.getErrorCode());
    }

    @Test
    @DisplayName("F3: attached, but the reply was lost -> retry with the same key returns the same photo; nothing deleted, one asset, one slot")
    void attachedButReplyLost() {
        String bookingId = inProgressBooking();
        String key = key();
        doAnswer(inv -> {
            inv.callRealMethod();
            throw new DataAccessResourceFailureException("reply lost");
        }).when(records).attach(anyString(), anyString(), any());

        assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key, photo()));
        doAnswer(inv -> inv.callRealMethod()).when(records).attach(anyString(), anyString(), any());

        CompletionPhotoResponse retried = photoService.upload(bookingId, PROVIDER, key, photo());

        assertEquals(CompletionPhotoUploadStatus.READY, upload(retried.photoRef()).getStatus());
        assertEquals(0, photoService.cleanUp(afterLease(), 10));
        verify(storage, times(1)).store(anyString(), any(), any());
        verify(storage, never()).delete(anyString());
        assertEquals(1, completion(bookingId).getPhotoSlots().size());
        signIn(PROVIDER, Role.PROVIDER);
        completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of(retried.photoRef())));
        assertEquals(List.of(retried.photoRef()), completion(bookingId).getPhotoUrls());
    }

    @Test
    @DisplayName("F3: stored and attached, the link fails -> success without a link; a retry returns the same photo without a new asset or slot")
    void linkFailure() {
        String bookingId = inProgressBooking();
        String key = key();
        when(storage.signedUrl(anyString(), anyString(), any())).thenThrow(new IllegalStateException("signing down"));

        CompletionPhotoResponse first = photoService.upload(bookingId, PROVIDER, key, photo());
        CompletionPhotoResponse second = photoService.upload(bookingId, PROVIDER, key, photo());

        assertNull(first.url());
        assertEquals(first.photoRef(), second.photoRef());
        assertEquals(CompletionPhotoUploadStatus.READY, upload(first.photoRef()).getStatus());
        verify(storage, times(1)).store(anyString(), any(), any());
        assertEquals(1, completion(bookingId).getPhotoSlots().size());
        assertEquals(1, uploadsOf(bookingId).size());
    }

    @Test
    @DisplayName("F3: storage and delete both fail -> slot revoked at once (never attachable), PENDING; delete retried with backoff, then deleted twice and discarded; the key can be used again")
    void cleanupFailureThenRecovery() {
        String bookingId = inProgressBooking();
        String key = key();
        when(storage.store(anyString(), any(), any())).thenThrow(new IllegalStateException("timeout"));
        doThrow(new IllegalStateException("delete down")).when(storage).delete(anyString());

        ApiException ex = assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key, photo()));
        assertEquals("COMPLETION_PHOTO_UPLOAD_FAILED", ex.getErrorCode());
        CompletionPhotoUpload record = uploadsOf(bookingId).get(0);
        assertEquals(CompletionPhotoUploadStatus.PENDING, record.getStatus());
        assertTrue(completion(bookingId).getPhotoSlots().isEmpty());

        Instant firstRun = Instant.now().plusSeconds(5);
        assertEquals(0, photoService.cleanUp(firstRun, 10));
        CompletionPhotoUpload stillPending = upload(record.getId());
        assertEquals(CompletionPhotoUploadStatus.PENDING, stillPending.getStatus());
        assertEquals(1, stillPending.getCleanupAttempts());
        assertFalse(stillPending.getCleanupAfter().isBefore(firstRun.plus(CompletionPhotoService.CLEANUP_FIRST_RETRY).minusSeconds(1)));

        doNothing().when(storage).delete(anyString());
        Instant secondRun = firstRun.plus(Duration.ofMinutes(11));
        assertEquals(1, photoService.cleanUp(secondRun, 10));
        assertEquals(CompletionPhotoUploadStatus.PENDING, upload(record.getId()).getStatus());
        assertEquals(1, photoService.cleanUp(afterGrace(secondRun), 10));
        assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(record.getId()).getStatus());

        doAnswer(inv -> new CompletionPhotoStorage.StoredPhoto(inv.getArgument(0), "jpg"))
                .when(storage).store(anyString(), any(), any());
        CompletionPhotoResponse again = photoService.upload(bookingId, PROVIDER, key, photo());
        assertEquals(CompletionPhotoUploadStatus.READY, upload(again.photoRef()).getStatus());
        assertEquals(List.of(again.photoRef()), completion(bookingId).getPhotoSlots());
    }

    // ------------------------------------------------------------------ F3-R1 cleanup vs attach (re-review)

    /** Blocks the first storage upload inside Cloudinary until released; reports when it started. */
    private CountDownLatch[] blockFirstStore() {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (first.getAndSet(false)) {
                started.countDown();
                assertTrue(release.await(30, TimeUnit.SECONDS));
            }
            return new CompletionPhotoStorage.StoredPhoto(inv.getArgument(0), "jpg");
        }).when(storage).store(anyString(), any(), any());
        return new CountDownLatch[] {started, release};
    }

    @Test
    @DisplayName("F3-R1: upload delayed beyond its lease -> cleanup revokes and deletes; the late upload cannot attach, deletes its own asset, 409 UPLOAD_EXPIRED; mark completed rejects the reference")
    void slowUploadRevokedByCleanup() throws Exception {
        String bookingId = inProgressBooking();
        CountDownLatch[] store = blockFirstStore();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CompletionPhotoResponse> slow = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key(), photo()));
            assertTrue(store[0].await(20, TimeUnit.SECONDS));
            String ref = uploadsOf(bookingId).get(0).getId();

            // Cleanup claims the expired upload while Cloudinary is still busy: slot revoked, asset deleted (absent)
            Instant firstPass = afterLease();
            assertEquals(1, photoService.cleanUp(firstPass, 10));
            verify(storage, times(1)).delete(ref);
            assertFalse(completion(bookingId).getPhotoSlots().contains(ref));

            store[1].countDown(); // the late storage upload finishes now
            Throwable failure = assertThrows(Exception.class, () -> slow.get(20, TimeUnit.SECONDS)).getCause();
            assertEquals("COMPLETION_PHOTO_UPLOAD_EXPIRED", errorCode(failure));

            verify(storage, times(2)).delete(ref); // the request deleted the late asset itself
            assertFalse(completion(bookingId).getPhotoIds().contains(ref));
            assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(ref).getStatus());
            signIn(PROVIDER, Role.PROVIDER);
            ApiException rejected = assertThrows(ApiException.class, () -> completionService.markCompleted(bookingId,
                    PROVIDER, new MarkCompletedRequest("Done", List.of(ref))));
            assertEquals("INVALID_COMPLETION_PHOTO", rejected.getErrorCode());
            completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of()));
            assertEquals(BookingStatus.COMPLETION_PENDING, bookingRepository.findById(bookingId).orElseThrow().getStatus());
        } finally {
            store[1].countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F3-R3: request paused after insertPending, before reserveSlot; cleanup revokes and discards it -> the resumed request cannot reserve, stores nothing, 409 UPLOAD_EXPIRED; a same-key retry works")
    void pausedBeforeReservationRevokedByCleanup() throws Exception {
        String bookingId = inProgressBooking();
        String key = key();
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (first.getAndSet(false)) {
                reached.countDown();
                assertTrue(release.await(30, TimeUnit.SECONDS));
            }
            return inv.callRealMethod();
        }).when(records).reserveSlot(anyString(), anyString(), anyInt(), any());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CompletionPhotoResponse> paused = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key, photo()));
            assertTrue(reached.await(20, TimeUnit.SECONDS)); // insertPending done, reserveSlot not yet run
            String ref = uploadsOf(bookingId).get(0).getId();
            assertTrue(completion(bookingId).getPhotoSlots().isEmpty());

            // Cleanup runs to the end while the request is paused: revoke (fence) + delete, then delete again + discard
            Instant firstPass = afterLease();
            assertEquals(1, photoService.cleanUp(firstPass, 10));
            assertTrue(completion(bookingId).getPhotoRevoked().contains(ref));
            assertEquals(1, photoService.cleanUp(afterGrace(firstPass), 10));
            assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(ref).getStatus());
            verify(storage, times(2)).delete(ref);

            release.countDown(); // the delayed reserveSlot runs now
            Throwable failure = assertThrows(Exception.class, () -> paused.get(20, TimeUnit.SECONDS)).getCause();
            assertEquals("COMPLETION_PHOTO_UPLOAD_EXPIRED", errorCode(failure));

            verify(storage, never()).store(anyString(), any(), any()); // no asset was ever created
            ServiceCompletion afterResume = completion(bookingId);
            assertFalse(afterResume.getPhotoSlots().contains(ref));
            assertFalse(afterResume.getPhotoIds().contains(ref));
            assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(ref).getStatus());
            assertEquals(0, photoService.cleanUp(afterGrace(afterGrace(firstPass)), 10));

            // A valid retry with the same key proceeds safely: new reference, one slot, attachable
            CompletionPhotoResponse retried = photoService.upload(bookingId, PROVIDER, key, photo());
            assertFalse(ref.equals(retried.photoRef()));
            assertEquals(CompletionPhotoUploadStatus.READY, upload(retried.photoRef()).getStatus());
            assertEquals(List.of(retried.photoRef()), completion(bookingId).getPhotoSlots());
            verify(storage, times(1)).store(anyString(), any(), any());

            signIn(PROVIDER, Role.PROVIDER);
            ApiException rejected = assertThrows(ApiException.class, () -> completionService.markCompleted(bookingId,
                    PROVIDER, new MarkCompletedRequest("Done", List.of(ref))));
            assertEquals("INVALID_COMPLETION_PHOTO", rejected.getErrorCode());
            completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of(retried.photoRef())));
            assertEquals(List.of(retried.photoRef()), completion(bookingId).getPhotoUrls());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F3-R1: attach wins the race -> cleanup finds it attached, marks READY and never deletes it; mark completed keeps it")
    void attachBeforeCleanupIsKept() {
        String bookingId = inProgressBooking();
        // The request attached, then stopped before READY (unknown outcome), so it is still PENDING
        doAnswer(inv -> {
            inv.callRealMethod();
            throw new DataAccessResourceFailureException("reply lost");
        }).when(records).attach(anyString(), anyString(), any());
        assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));
        String ref = uploadsOf(bookingId).get(0).getId();
        signIn(PROVIDER, Role.PROVIDER);
        completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of(ref)));

        assertEquals(1, photoService.cleanUp(afterLease(), 10));

        verify(storage, never()).delete(anyString());
        assertEquals(CompletionPhotoUploadStatus.READY, upload(ref).getStatus());
        assertEquals(List.of(ref), completion(bookingId).getPhotoUrls());
        assertEquals(List.of("https://signed/" + ref), completionService.getCompletion(bookingId, PROVIDER).photoUrls());
    }

    @Test
    @DisplayName("F3-R1: cleanup revokes while the asset is being deleted, attach comes in between -> attach refused; attached evidence never deleted")
    void attachDuringDisposalIsRefused() throws Exception {
        String bookingId = inProgressBooking();
        CountDownLatch[] store = blockFirstStore();
        CountDownLatch deleteStarted = new CountDownLatch(1);
        CountDownLatch releaseDelete = new CountDownLatch(1);
        AtomicBoolean firstDelete = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (firstDelete.getAndSet(false)) {
                deleteStarted.countDown();
                assertTrue(releaseDelete.await(30, TimeUnit.SECONDS));
            }
            return null;
        }).when(storage).delete(anyString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<CompletionPhotoResponse> upload = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key(), photo()));
            assertTrue(store[0].await(20, TimeUnit.SECONDS));
            String ref = uploadsOf(bookingId).get(0).getId();

            Future<Integer> cleanup = pool.submit(() -> photoService.cleanUp(afterLease(), 10));
            assertTrue(deleteStarted.await(20, TimeUnit.SECONDS)); // slot already revoked, delete in progress

            store[1].countDown(); // the upload finishes and tries to attach during the delete
            Throwable failure = assertThrows(Exception.class, () -> upload.get(20, TimeUnit.SECONDS)).getCause();
            assertEquals("COMPLETION_PHOTO_UPLOAD_EXPIRED", errorCode(failure));
            releaseDelete.countDown();
            assertEquals(1, cleanup.get(20, TimeUnit.SECONDS));

            assertFalse(completion(bookingId).getPhotoIds().contains(ref));
            assertTrue(completion(bookingId).getPhotoSlots().isEmpty());
        } finally {
            store[1].countDown();
            releaseDelete.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F3-R1: late storage completion after cleanup, request gone -> the second cleanup pass deletes the late asset and discards")
    void lateCompletionCaughtBySecondPass() {
        String bookingId = inProgressBooking();
        // The request stored the photo, then failed before attaching (unknown outcome) – nobody deletes it inline
        doThrow(new DataAccessResourceFailureException("MongoDB down")).when(records).attach(anyString(), anyString(), any());
        assertThrows(ApiException.class, () -> photoService.upload(bookingId, PROVIDER, key(), photo()));
        String ref = uploadsOf(bookingId).get(0).getId();

        Instant firstPass = afterLease();
        assertEquals(1, photoService.cleanUp(firstPass, 10));
        // Not deleted for good yet: a slow upload could still create the asset, so a second delete is planned
        assertEquals(CompletionPhotoUploadStatus.PENDING, upload(ref).getStatus());
        assertEquals(0, photoService.cleanUp(firstPass.plusSeconds(60), 10));

        assertEquals(1, photoService.cleanUp(afterGrace(firstPass), 10));
        verify(storage, times(2)).delete(ref);
        assertEquals(CompletionPhotoUploadStatus.DISCARDED, upload(ref).getStatus());
        assertTrue(completion(bookingId).getPhotoSlots().isEmpty());
        assertFalse(completion(bookingId).getPhotoIds().contains(ref));
    }

    // ------------------------------------------------------------------ F3-R2 idempotent READY (re-review)

    /** Holds the first finalizeReady call (the original request) until released. */
    private CountDownLatch[] holdFirstFinalize() {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (first.getAndSet(false)) {
                reached.countDown();
                assertTrue(release.await(30, TimeUnit.SECONDS));
            }
            return inv.callRealMethod();
        }).when(records).finalizeReady(anyString(), any());
        return new CountDownLatch[] {reached, release};
    }

    @Test
    @DisplayName("F3-R2: original request and a same-key retry finalize the same attached upload -> both get the same valid reference; one asset, one slot, mark completed accepts it")
    void originalAndRetryFinalizeConcurrently() throws Exception {
        String bookingId = inProgressBooking();
        String key = key();
        CountDownLatch[] finalize = holdFirstFinalize();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CompletionPhotoResponse> original = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key, photo()));
            assertTrue(finalize[0].await(20, TimeUnit.SECONDS)); // attached, READY not saved yet

            CompletionPhotoResponse retry = photoService.upload(bookingId, PROVIDER, key, photo());
            finalize[1].countDown();
            CompletionPhotoResponse first = original.get(20, TimeUnit.SECONDS);

            assertEquals(first.photoRef(), retry.photoRef());
            assertEquals(CompletionPhotoUploadStatus.READY, upload(first.photoRef()).getStatus());
            verify(storage, times(1)).store(anyString(), any(), any());
            verify(storage, never()).delete(anyString());
            assertEquals(List.of(first.photoRef()), completion(bookingId).getPhotoSlots());
            assertEquals(List.of(first.photoRef()), completion(bookingId).getPhotoIds());
            signIn(PROVIDER, Role.PROVIDER);
            completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of(first.photoRef())));
            assertEquals(List.of(first.photoRef()), completion(bookingId).getPhotoUrls());
        } finally {
            finalize[1].countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F3-R2: original request and the cleanup job finalize the same attached upload -> the request succeeds, nothing deleted or released")
    void originalAndCleanupFinalizeConcurrently() throws Exception {
        String bookingId = inProgressBooking();
        CountDownLatch[] finalize = holdFirstFinalize();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CompletionPhotoResponse> original = pool.submit(() -> photoService.upload(bookingId, PROVIDER, key(), photo()));
            assertTrue(finalize[0].await(20, TimeUnit.SECONDS));

            assertEquals(1, photoService.cleanUp(afterLease(), 10)); // finds it attached -> READY
            finalize[1].countDown();
            CompletionPhotoResponse result = original.get(20, TimeUnit.SECONDS);

            assertEquals(CompletionPhotoUploadStatus.READY, upload(result.photoRef()).getStatus());
            verify(storage, never()).delete(anyString());
            assertEquals(List.of(result.photoRef()), completion(bookingId).getPhotoSlots());
            assertEquals(List.of(result.photoRef()), completion(bookingId).getPhotoIds());
            signIn(PROVIDER, Role.PROVIDER);
            completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", List.of(result.photoRef())));
        } finally {
            finalize[1].countDown();
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Starts {@code count} calls at the same moment; returns each result or the exception it threw. */
    private List<Object> runConcurrently(int count, java.util.concurrent.Callable<CompletionPhotoResponse> call)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        return call.call();
                    } catch (RuntimeException ex) {
                        return ex;
                    }
                }));
            }
            assertTrue(ready.await(20, TimeUnit.SECONDS));
            go.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }
}
