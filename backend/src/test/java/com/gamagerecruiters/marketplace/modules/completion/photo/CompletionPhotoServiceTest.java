package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;

/** S02 completion photo rules: who, when, which files, how many, and which references mark-completed accepts. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CompletionPhotoServiceTest {

    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");

    static final byte[] JPEG = jpeg(1024);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Mock
    private BookingFacade bookingFacade;

    @Mock
    private ServiceCompletionRepository completionRepository;

    @Mock
    private MongoTemplate mongoTemplate;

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
        service = new CompletionPhotoService(bookingFacade, completionRepository, mongoTemplate, storage,
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        when(completionRepository.findByBookingId(BOOKING)).thenReturn(Optional.of(started()));
        when(storage.isAvailable()).thenReturn(true);
        when(storage.store(eq(BOOKING), any(), any())).thenReturn(
                new CompletionPhotoStorage.StoredPhoto("completion/booking-1/abc", "jpg"));
        when(storage.signedUrl(anyString(), anyString(), any())).thenAnswer(inv -> "https://signed/" + inv.getArgument(0));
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

    private static void assertCode(Exception ex, HttpStatus status, String code) {
        ApiException api = assertInstanceOf(ApiException.class, ex);
        assertEquals(status, api.getStatus());
        assertEquals(code, api.getErrorCode());
    }

    @Test
    @DisplayName("Provider uploads a JPEG while IN_PROGRESS: stored privately, reference recorded, expiring link returned")
    void uploadsPhoto() {
        CompletionPhotoResponse response = service.upload(BOOKING, PROVIDER, file("../../home.jpg", "image/jpeg", JPEG));

        assertEquals("completion/booking-1/abc", response.photoRef());
        assertEquals("https://signed/completion/booking-1/abc", response.url());
        assertEquals(NOW.plus(CompletionPhotoService.LINK_LIFETIME), response.expiresAt());
        verify(storage).store(BOOKING, JPEG, CompletionPhotoType.JPEG);
        ArgumentCaptor<CompletionPhotoUpload> saved = ArgumentCaptor.forClass(CompletionPhotoUpload.class);
        verify(mongoTemplate).insert(saved.capture());
        assertEquals(BOOKING, saved.getValue().getBookingId());
        assertEquals(PROVIDER, saved.getValue().getProviderId());
        assertEquals(JPEG.length, saved.getValue().getSizeBytes());
    }

    @Test
    @DisplayName("PNG and WEBP are accepted by content")
    void pngAndWebp() {
        service.upload(BOOKING, PROVIDER, file("a.png", "image/png", PNG));
        service.upload(BOOKING, PROVIDER, file("b.webp", "image/webp", WEBP));
        verify(storage).store(BOOKING, PNG, CompletionPhotoType.PNG);
        verify(storage).store(BOOKING, WEBP, CompletionPhotoType.WEBP);
    }

    @Test
    @DisplayName("A file named .jpg that is not an image is rejected by its content (400), nothing stored")
    void fakeImageRejected() {
        byte[] text = "<html><script>alert(1)</script></html>".getBytes();
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("photo.jpg", "image/jpeg", text))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_TYPE_NOT_ALLOWED");
        verify(storage, never()).store(anyString(), any(), any());
    }

    @Test
    @DisplayName("Empty and larger than 5 MB files are rejected (400)")
    void sizeRules() {
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", new byte[0]))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_REQUIRED");
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("big.jpg", "image/jpeg", jpeg(5 * 1024 * 1024 + 1)))),
                HttpStatus.BAD_REQUEST, "COMPLETION_PHOTO_TOO_LARGE");
    }

    @Test
    @DisplayName("Only the booking's provider can upload (403); the customer cannot")
    void onlyProvider() {
        assertThrows(AccessDeniedException.class,
                () -> service.upload(BOOKING, CUSTOMER, file("a.jpg", "image/jpeg", JPEG)));
        assertThrows(AccessDeniedException.class,
                () -> service.upload(BOOKING, "other-provider", file("a.jpg", "image/jpeg", JPEG)));
    }

    @Test
    @DisplayName("Not IN_PROGRESS, or already marked completed -> 409 COMPLETION_PHOTO_NOT_ALLOWED")
    void onlyWhileInProgress() {
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.CONFIRMED));
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", JPEG))),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");

        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        ServiceCompletion marked = started();
        marked.setMarkedCompletedAt(NOW.minusSeconds(60));
        when(completionRepository.findByBookingId(BOOKING)).thenReturn(Optional.of(marked));
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", JPEG))),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_NOT_ALLOWED");
    }

    @Test
    @DisplayName("Upload limit per booking -> 409; storage not configured -> 503; storage failure -> 502")
    void limitsAndStorageErrors() {
        when(mongoTemplate.count(any(Query.class), eq(CompletionPhotoUpload.class)))
                .thenReturn((long) CompletionPhotoService.MAX_UPLOADS_PER_BOOKING);
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", JPEG))),
                HttpStatus.CONFLICT, "COMPLETION_PHOTO_LIMIT_REACHED");

        when(mongoTemplate.count(any(Query.class), eq(CompletionPhotoUpload.class))).thenReturn(0L);
        when(storage.isAvailable()).thenReturn(false);
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", JPEG))),
                HttpStatus.SERVICE_UNAVAILABLE, "COMPLETION_PHOTO_STORAGE_UNAVAILABLE");

        when(storage.isAvailable()).thenReturn(true);
        when(storage.store(anyString(), any(), any())).thenThrow(new IllegalStateException("down"));
        assertCode(assertThrows(ApiException.class,
                () -> service.upload(BOOKING, PROVIDER, file("a.jpg", "image/jpeg", JPEG))),
                HttpStatus.BAD_GATEWAY, "COMPLETION_PHOTO_UPLOAD_FAILED");
        verify(mongoTemplate, never()).insert(any(CompletionPhotoUpload.class));
    }

    @Test
    @DisplayName("Mark-completed references: all uploaded for this booking and provider -> OK; unknown or duplicate -> 400")
    void requireUploaded() {
        List<String> refs = List.of("completion/booking-1/a", "completion/booking-1/b");
        when(mongoTemplate.count(any(Query.class), eq(CompletionPhotoUpload.class))).thenReturn(2L);
        service.requireUploaded(BOOKING, PROVIDER, refs);
        service.requireUploaded(BOOKING, PROVIDER, List.of());

        when(mongoTemplate.count(any(Query.class), eq(CompletionPhotoUpload.class))).thenReturn(1L);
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
        when(mongoTemplate.find(any(Query.class), eq(CompletionPhotoUpload.class))).thenReturn(List.of(upload));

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
