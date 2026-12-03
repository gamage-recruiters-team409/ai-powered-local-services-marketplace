package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;

/**
 * S02 completion photo rules: who, when, which files, the upload steps in order, and the failure handling of
 * PR #89 F1–F3 (the MongoDB steps themselves are tested on a real database in CompletionPhotoIntegrationTest).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CompletionPhotoServiceTest {

    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final String KEY = "file-key-0001";
    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");

    static final byte[] JPEG = jpeg(1024);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Mock
    private BookingFacade bookingFacade;

    @Mock
    private ServiceCompletionRepository completionRepository;

    @Mock
    private CompletionPhotoRecords records;

    @Mock
    private CompletionPhotoStorage storage;

    private CompletionPhotoService service;

    static byte[] jpeg(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 1);
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) 0xD8;
        bytes[2] = (byte) 0xFF;
        return bytes;
    }

    @BeforeEach
    void setUp() {
        service = new CompletionPhotoService(bookingFacade, completionRepository, records, storage,
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        when(completionRepository.findByBookingId(BOOKING)).thenReturn(Optional.of(started()));
        when(storage.isAvailable()).thenReturn(true);
        when(storage.store(anyString(), any(), any())).thenAnswer(inv ->
                new CompletionPhotoStorage.StoredPhoto(inv.getArgument(0), "jpg"));
        when(storage.signedUrl(anyString(), anyString(), any())).thenAnswer(inv -> "https://signed/" + inv.getArgument(0));
        when(records.findByKey(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(records.insertPending(any())).thenReturn(true);
        when(records.reserveSlot(eq(BOOKING), anyString(), anyInt(), any()))
                .thenReturn(CompletionPhotoRecords.Reservation.RESERVED);
        when(records.attach(eq(BOOKING), anyString(), any())).thenReturn(true);
        when(records.finalizeReady(anyString(), any())).thenReturn(CompletionPhotoRecords.Finalization.READY);
        when(records.markDiscarded(anyString(), any())).thenReturn(true);
        when(records.revokeSlot(eq(BOOKING), anyString())).thenReturn(CompletionPhotoRecords.Revocation.REVOKED);
        when(records.isEligible(BOOKING)).thenReturn(false);
    }

    private static BookingParticipants booking(BookingStatus status) {
        return new BookingParticipants(BOOKING, null, "listing-1", CUSTOMER, PROVIDER, status,
                NOW.minusSeconds(7200), NOW.minusSeconds(600));
    }

    private static ServiceCompletion started() {
        ServiceCompletion completion = new ServiceCompletion();
        completion.setBookingId(BOOKING);
        completion.setStartedAt(NOW.minusSeconds(3600));
        return completion;
    }

    private static MockMultipartFile file(String name, String contentType, byte[] content) {
        return new MockMultipartFile("file", name, contentType, content);
    }

    private static MockMultipartFile jpegFile() {
        return file("../../home.jpg", "image/jpeg", JPEG);
    }

    private static void assertCode(Exception ex, HttpStatus status, String code) {
        ApiException api = assertInstanceOf(ApiException.class, ex);
        assertEquals(status, api.getStatus());
        assertEquals(code, api.getErrorCode());
    }

    private CompletionPhotoUpload insertedRecord() {
        ArgumentCaptor<CompletionPhotoUpload> saved = ArgumentCaptor.forClass(CompletionPhotoUpload.class);
        verify(records).insertPending(saved.capture());
        return saved.getValue();
    }

    // ------------------------------------------------------------------ happy path and rules

    @Test
    @DisplayName("Upload: PENDING record -> slot -> storage -> attach -> READY -> expiring link, in this order")
    void uploadsPhotoInOrder() {
        CompletionPhotoResponse response = service.upload(BOOKING, PROVIDER, KEY, jpegFile());

        CompletionPhotoUpload record = insertedRecord();
        assertTrue(record.getId().startsWith("completion/booking-1/"));
        assertEquals(PROVIDER, record.getProviderId());
        assertEquals(KEY, record.getUploadKey());
        assertEquals(CompletionPhotoUploadStatus.PENDING, record.getStatus());
        assertEquals(JPEG.length, record.getSizeBytes());
        assertEquals(NOW.plus(CompletionPhotoService.PENDING_LEASE), record.getCleanupAfter());

        assertEquals(record.getId(), response.photoRef());
        assertEquals("https://signed/" + record.getId(), response.url());
        assertEquals(NOW.plus(CompletionPhotoService.LINK_LIFETIME), response.expiresAt());

        InOrder order = inOrder(records, storage);
        order.verify(records).insertPending(any());
        order.verify(records).reserveSlot(BOOKING, record.getId(), CompletionPhotoService.MAX_UPLOADS_PER_BOOKING, NOW);
        order.verify(storage).store(record.getId(), JPEG, CompletionPhotoType.JPEG);
        order.verify(records).attach(BOOKING, record.getId(), NOW);
        order.verify(records).finalizeReady(record.getId(), NOW);
        verify(storage, never()).delete(anyString());
        verify(records, never()).revokeSlot(anyString(), anyString());
    }

    @Test
    @DisplayName("PNG and WEBP are accepted by content")
    void pngAndWebp() {
        service.upload(BOOKING, PROVIDER, null, file("a.png", "image/png", PNG));
        service.upload(BOOKING, PROVIDER, null, file("b.webp", "image/webp", WEBP));
        verify(storage).store(anyString(), eq(PNG), eq(CompletionPhotoType.PNG));
        verify(storage).store(anyString(), eq(WEBP), eq(CompletionPhotoType.WEBP));
    }

    @Test
    @DisplayName("A file named .jpg that is not an image is rejected by its content (400), nothing recorded or stored")
    void fakeImageRejected() {
        byte[] text = "<html><script>alert(1)</script></html>".getBytes();
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, null, file("photo.jpg", "image/jpeg", text))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_TYPE_NOT_ALLOWED");
        verify(records, never()).insertPending(any());
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("Empty and larger than 5 MB files are rejected (400); an invalid upload key is rejected (400)")
    void sizeAndKeyRules() {
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, null, file("a.jpg", "image/jpeg", new byte[0]))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_REQUIRED");
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, null, file("big.jpg", "image/jpeg", jpeg(5 * 1024 * 1024 + 1)))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_TOO_LARGE");
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, "bad key!", jpegFile())),
                HttpStatus.BAD_REQUEST, "INVALID_UPLOAD_KEY");
        verify(records, never()).insertPending(any());
    }

    @Test
    @DisplayName("Only the booking's provider can upload (403); the customer cannot")
    void onlyProvider() {
        assertThrows(AccessDeniedException.class, () -> service.upload(BOOKING, CUSTOMER, null, jpegFile()));
        assertThrows(AccessDeniedException.class, () -> service.upload(BOOKING, "other-provider", null, jpegFile()));
        verify(records, never()).insertPending(any());
    }

    @Test
    @DisplayName("Not IN_PROGRESS, marked completed or issue raised -> 409 COMPLETION_PHOTO_NOT_ALLOWED before anything is stored")
    void onlyWhileInProgress() {
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.CONFIRMED));
        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, null, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");

        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        ServiceCompletion marked = started();
        marked.setMarkedCompletedAt(NOW.minusSeconds(60));
        when(completionRepository.findByBookingId(BOOKING)).thenReturn(Optional.of(marked));
        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, null, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");

        ServiceCompletion issue = started();
        issue.setIssueRaisedAt(NOW.minusSeconds(60));
        when(completionRepository.findByBookingId(BOOKING)).thenReturn(Optional.of(issue));
        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, null, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("Storage not configured -> 503 and nothing recorded")
    void storageUnavailable() {
        when(storage.isAvailable()).thenReturn(false);
        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, null, jpegFile())),
                HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_STORAGE_UNAVAILABLE");
        verify(records, never()).insertPending(any());
    }

    // ------------------------------------------------------------------ F1 slot reservation

    @Test
    @DisplayName("F1: no slot (limit reached) -> 409 LIMIT_REACHED, record discarded, nothing stored")
    void limitReached() {
        when(records.reserveSlot(eq(BOOKING), anyString(), anyInt(), any()))
                .thenReturn(CompletionPhotoRecords.Reservation.LIMIT_REACHED);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_LIMIT_REACHED");

        String ref = insertedRecord().getId();
        verify(records).markDiscarded(ref, NOW);
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("F1/F2: completion moved on before the slot -> 409 NOT_ALLOWED, nothing stored")
    void reservationNotAllowed() {
        when(records.reserveSlot(eq(BOOKING), anyString(), anyInt(), any()))
                .thenReturn(CompletionPhotoRecords.Reservation.NOT_ALLOWED);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("F3-R3: upload already revoked by cleanup before reserving -> 409 UPLOAD_EXPIRED, discarded, nothing stored")
    void reservationRevoked() {
        when(records.reserveSlot(eq(BOOKING), anyString(), anyInt(), any()))
                .thenReturn(CompletionPhotoRecords.Reservation.REVOKED);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_UPLOAD_EXPIRED");

        String ref = insertedRecord().getId();
        verify(records).markDiscarded(ref, NOW);
        verify(storage, never()).store(anyString(), any(), any());
        verify(records, never()).attach(anyString(), anyString(), any());
    }

    // ------------------------------------------------------------------ F2 lifecycle

    @Test
    @DisplayName("F2: marked completed during the upload -> attach fails -> slot revoked, asset deleted, discarded, 409")
    void completionMovedOnDuringUpload() {
        when(records.attach(eq(BOOKING), anyString(), any())).thenReturn(false);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");

        String ref = insertedRecord().getId();
        InOrder order = inOrder(storage, records);
        order.verify(records).revokeSlot(BOOKING, ref);
        order.verify(storage).delete(ref);
        order.verify(records).markDiscarded(ref, NOW);
        verify(records, never()).finalizeReady(anyString(), any());
    }

    @Test
    @DisplayName("F3-R1: the cleanup job revoked a slow upload -> attach fails -> asset deleted, discarded, 409 UPLOAD_EXPIRED")
    void slotRevokedDuringSlowUpload() {
        when(records.attach(eq(BOOKING), anyString(), any())).thenReturn(false);
        when(records.isEligible(BOOKING)).thenReturn(true);
        when(records.revokeSlot(eq(BOOKING), anyString())).thenReturn(CompletionPhotoRecords.Revocation.ABSENT);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_UPLOAD_EXPIRED");

        String ref = insertedRecord().getId();
        verify(storage).delete(ref);
        verify(records).markDiscarded(ref, NOW);
    }

    @Test
    @DisplayName("F3-R1: disposal never deletes an attached upload")
    void neverDeletesAttached() {
        when(records.attach(eq(BOOKING), anyString(), any())).thenReturn(false);
        when(records.revokeSlot(eq(BOOKING), anyString())).thenReturn(CompletionPhotoRecords.Revocation.ATTACHED);

        assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile()));

        verify(storage, never()).delete(anyString());
        verify(records, never()).markDiscarded(anyString(), any());
    }

    // ------------------------------------------------------------------ F3 partial failures

    @Test
    @DisplayName("F3/F3-R1: storage fails -> slot revoked, asset deleted, kept revoked for a second delete (late upload), 502")
    void storeFails() {
        when(storage.store(anyString(), any(), any())).thenThrow(new IllegalStateException("timeout"));

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.BAD_GATEWAY, "COMPLETION_PHOTO_UPLOAD_FAILED");

        String ref = insertedRecord().getId();
        InOrder order = inOrder(storage, records);
        order.verify(records).revokeSlot(BOOKING, ref);
        order.verify(storage).delete(ref);
        order.verify(records).markRevoked(ref, NOW, NOW.plus(CompletionPhotoService.LATE_UPLOAD_GRACE));
        verify(records, never()).markDiscarded(anyString(), any());
    }

    @Test
    @DisplayName("F3: storage fails and the delete fails too -> left PENDING for the cleanup job (slot kept), 502")
    void storeAndDeleteFail() {
        when(storage.store(anyString(), any(), any())).thenThrow(new IllegalStateException("timeout"));
        doThrow(new IllegalStateException("down")).when(storage).delete(anyString());

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.BAD_GATEWAY, "COMPLETION_PHOTO_UPLOAD_FAILED");

        String ref = insertedRecord().getId();
        verify(records).scheduleCleanup(ref, NOW, NOW);
        verify(records, never()).markRevoked(anyString(), any(), any());
        verify(records, never()).markDiscarded(anyString(), any());
    }

    @Test
    @DisplayName("F3: stored, then the database step fails with an unknown outcome -> asset kept (may be attached), 503")
    void attachOutcomeUnknown() {
        when(records.attach(eq(BOOKING), anyString(), any())).thenThrow(new IllegalStateException("network"));

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_UPLOAD_PENDING");

        verify(storage, never()).delete(anyString());
        verify(records, never()).revokeSlot(anyString(), anyString());
    }

    @Test
    @DisplayName("F3: stored and attached, but the link fails -> success with the reference (url null), nothing undone")
    void linkFails() {
        when(storage.signedUrl(anyString(), anyString(), any())).thenThrow(new IllegalStateException("sign"));

        CompletionPhotoResponse response = service.upload(BOOKING, PROVIDER, KEY, jpegFile());

        assertEquals(insertedRecord().getId(), response.photoRef());
        assertNull(response.url());
        verify(records).finalizeReady(response.photoRef(), NOW);
        verify(storage, never()).delete(anyString());
    }

    @Test
    @DisplayName("F3/F4: retry with the same upload key returns the same photo – no new record, slot or asset")
    void retryWithSameKey() {
        CompletionPhotoUpload ready = new CompletionPhotoUpload();
        ready.setId("completion/booking-1/abc");
        ready.setBookingId(BOOKING);
        ready.setStatus(CompletionPhotoUploadStatus.READY);
        ready.setFormat("jpg");
        when(records.findByKey(BOOKING, PROVIDER, KEY)).thenReturn(Optional.of(ready));

        CompletionPhotoResponse response = service.upload(BOOKING, PROVIDER, KEY, jpegFile());

        assertEquals("completion/booking-1/abc", response.photoRef());
        assertEquals("https://signed/completion/booking-1/abc", response.url());
        verify(records, never()).insertPending(any());
        verify(records, never()).reserveSlot(anyString(), anyString(), anyInt(), any());
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("F3: retry while the same key is still PENDING and not attached -> 409 UPLOAD_IN_PROGRESS")
    void retryWhilePending() {
        CompletionPhotoUpload pending = new CompletionPhotoUpload();
        pending.setId("completion/booking-1/abc");
        pending.setBookingId(BOOKING);
        pending.setStatus(CompletionPhotoUploadStatus.PENDING);
        when(records.findByKey(BOOKING, PROVIDER, KEY)).thenReturn(Optional.of(pending));
        when(records.isAttached(BOOKING, "completion/booking-1/abc")).thenReturn(false);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_UPLOAD_IN_PROGRESS");
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("F3-R2: a same-key retry or the cleanup job finalized it first (ALREADY_READY) -> success, attachment untouched")
    void alreadyReadyIsSuccess() {
        when(records.finalizeReady(anyString(), any())).thenReturn(CompletionPhotoRecords.Finalization.ALREADY_READY);

        CompletionPhotoResponse response = service.upload(BOOKING, PROVIDER, KEY, jpegFile());

        assertEquals(insertedRecord().getId(), response.photoRef());
        verify(records, never()).revokeSlot(anyString(), anyString());
        verify(storage, never()).delete(anyString());
    }

    @Test
    @DisplayName("F3-R2: finalize reports DISCARDED after attach -> 503, but the attachment is never removed")
    void discardedAfterAttachNeverReleases() {
        when(records.finalizeReady(anyString(), any())).thenReturn(CompletionPhotoRecords.Finalization.DISCARDED);

        assertCode(assertThrows(ApiException.class, () -> service.upload(BOOKING, PROVIDER, KEY, jpegFile())),
                HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_UPLOAD_PENDING");
        verify(records, never()).revokeSlot(anyString(), anyString());
        verify(storage, never()).delete(anyString());
    }

    @Test
    @DisplayName("F3-R2: retry while the same key is PENDING but already attached -> finalized (idempotent) and returned")
    void retryWhileAttachedPending() {
        CompletionPhotoUpload pending = new CompletionPhotoUpload();
        pending.setId("completion/booking-1/abc");
        pending.setBookingId(BOOKING);
        pending.setStatus(CompletionPhotoUploadStatus.PENDING);
        pending.setFormat("jpg");
        when(records.findByKey(BOOKING, PROVIDER, KEY)).thenReturn(Optional.of(pending));
        when(records.isAttached(BOOKING, "completion/booking-1/abc")).thenReturn(true);
        when(records.finalizeReady(anyString(), any())).thenReturn(CompletionPhotoRecords.Finalization.ALREADY_READY);

        assertEquals("completion/booking-1/abc", service.upload(BOOKING, PROVIDER, KEY, jpegFile()).photoRef());
        verify(storage, never()).store(anyString(), any(), any());
    }

    private CompletionPhotoUpload due(String id, Instant revokedAt) {
        CompletionPhotoUpload upload = new CompletionPhotoUpload();
        upload.setId(id);
        upload.setBookingId(BOOKING);
        upload.setStatus(CompletionPhotoUploadStatus.PENDING);
        upload.setRevokedAt(revokedAt);
        when(records.claimForCleanup(eq(id), any(), any())).thenReturn(Optional.of(upload));
        return upload;
    }

    @Test
    @DisplayName("F3-R1 cleanup: attached -> READY and never deleted; first pass revoke + delete + recheck; second pass DISCARDED")
    void cleanupPasses() {
        CompletionPhotoUpload attached = due("completion/booking-1/attached", null);
        CompletionPhotoUpload first = due("completion/booking-1/first", null);
        CompletionPhotoUpload second = due("completion/booking-1/second", NOW.minusSeconds(1000));
        when(records.findDueForCleanup(NOW, 10)).thenReturn(List.of(attached, first, second));
        when(records.revokeSlot(BOOKING, attached.getId())).thenReturn(CompletionPhotoRecords.Revocation.ATTACHED);
        when(records.revokeSlot(BOOKING, second.getId())).thenReturn(CompletionPhotoRecords.Revocation.ABSENT);

        assertEquals(3, service.cleanUp(NOW, 10));

        verify(records).finalizeReady(attached.getId(), NOW);
        verify(storage, never()).delete(attached.getId());
        InOrder order = inOrder(records, storage);
        order.verify(records).revokeSlot(BOOKING, first.getId());
        order.verify(storage).delete(first.getId());
        order.verify(records).markRevoked(first.getId(), NOW, NOW.plus(CompletionPhotoService.LATE_UPLOAD_GRACE));
        verify(storage).delete(second.getId());
        verify(records).markDiscarded(second.getId(), NOW);
    }

    @Test
    @DisplayName("Cleanup retry delay: 10 min, doubling, at most 6 h")
    void retryDelay() {
        assertEquals(Duration.ofMinutes(10), CompletionPhotoService.retryDelay(1));
        assertEquals(Duration.ofMinutes(20), CompletionPhotoService.retryDelay(2));
        assertEquals(Duration.ofMinutes(80), CompletionPhotoService.retryDelay(4));
        assertEquals(Duration.ofHours(6), CompletionPhotoService.retryDelay(20));
    }

    // ------------------------------------------------------------------ mark-completed and links

    @Test
    @DisplayName("Mark-completed references: all attached to this booking -> OK; unknown or duplicate -> 400")
    void requireUploaded() {
        when(records.attachedIds(BOOKING)).thenReturn(List.of("completion/booking-1/a", "completion/booking-1/b"));
        service.requireUploaded(BOOKING, PROVIDER, List.of("completion/booking-1/a", "completion/booking-1/b"));
        service.requireUploaded(BOOKING, PROVIDER, List.of());

        assertCode(assertThrows(ApiException.class, () -> service.requireUploaded(BOOKING, PROVIDER,
                List.of("completion/booking-1/a", "https://evil.example/p.jpg"))),
                HttpStatus.BAD_REQUEST, "INVALID_COMPLETION_PHOTO");
        assertCode(assertThrows(ApiException.class, () -> service.requireUploaded(BOOKING, PROVIDER,
                List.of("completion/booking-1/a", "completion/booking-1/a"))),
                HttpStatus.BAD_REQUEST, "INVALID_COMPLETION_PHOTO");
    }

    @Test
    @DisplayName("Links: stored references become expiring links; anything else is never shown")
    void links() {
        CompletionPhotoUpload upload = new CompletionPhotoUpload();
        upload.setId("completion/booking-1/a");
        upload.setBookingId(BOOKING);
        upload.setFormat("jpg");
        when(records.findKept(eq(BOOKING), any())).thenReturn(List.of(upload));

        List<String> links = service.links(BOOKING, List.of("completion/booking-1/a", "https://evil.example/p.jpg"));

        assertEquals(List.of("https://signed/completion/booking-1/a"), links);
        verify(storage).signedUrl("completion/booking-1/a", "jpg", NOW.plus(CompletionPhotoService.LINK_LIFETIME));
        assertTrue(service.links(BOOKING, List.of()).isEmpty());
    }

    @Test
    @DisplayName("Type detection: JPEG, PNG, WEBP by magic bytes; GIF, text and tiny files are not photos")
    void typeDetection() {
        assertEquals(Optional.of(CompletionPhotoType.JPEG), CompletionPhotoType.detect(JPEG));
        assertEquals(Optional.of(CompletionPhotoType.PNG), CompletionPhotoType.detect(PNG));
        assertEquals(Optional.of(CompletionPhotoType.WEBP), CompletionPhotoType.detect(WEBP));
        assertEquals(Optional.empty(), CompletionPhotoType.detect("GIF89a-------".getBytes()));
        assertEquals(Optional.empty(), CompletionPhotoType.detect("hello world!!".getBytes()));
        assertEquals(Optional.empty(), CompletionPhotoType.detect(new byte[] {(byte) 0xFF, (byte) 0xD8}));
        assertEquals(Optional.empty(), CompletionPhotoType.detect(null));
    }
}
