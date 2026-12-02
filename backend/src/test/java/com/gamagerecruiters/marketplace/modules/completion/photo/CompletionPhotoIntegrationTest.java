package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.completion.service.ServiceCompletionService;

/**
 * Real MongoDB: upload -> mark completed with the reference -> the customer sees an expiring link. An outside link
 * or another booking's photo is rejected and the booking stays IN_PROGRESS. Cloudinary itself is replaced by a fake.
 */
@SpringBootTest(properties = {
        "app.completion.auto-confirm.enabled=false",
        "app.completion.dispute-link.enabled=false",
        "app.completion.reminders.enabled=false"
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

    @BeforeEach
    void setUp() {
        completionRepository.deleteAll();
        bookingRepository.deleteAll();
        mongoTemplate.remove(new Query(), CompletionPhotoUpload.class);
        when(storage.isAvailable()).thenReturn(true);
        when(storage.store(anyString(), any(), any())).thenAnswer(inv -> new CompletionPhotoStorage.StoredPhoto(
                "completion/" + inv.getArgument(0) + "/" + UUID.randomUUID(), "jpg"));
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

    private static MockMultipartFile photo() {
        return new MockMultipartFile("file", "kitchen.jpg", "image/jpeg", CompletionPhotoServiceTest.JPEG);
    }

    @Test
    @DisplayName("Upload -> mark completed with the reference -> provider and customer get expiring links, never the raw reference")
    void uploadThenMarkCompleted() {
        String bookingId = inProgressBooking();
        signIn(PROVIDER, Role.PROVIDER);

        CompletionPhotoResponse uploaded = photoService.upload(bookingId, PROVIDER, photo());
        ServiceCompletionResponse marked = completionService.markCompleted(bookingId, PROVIDER,
                new MarkCompletedRequest("Cleaned the kitchen", List.of(uploaded.photoRef())));

        assertEquals(List.of("https://signed/" + uploaded.photoRef()), marked.photoUrls());
        assertEquals(List.of(uploaded.photoRef()), completionRepository.findByBookingId(bookingId).orElseThrow().getPhotoUrls());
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
        CompletionPhotoResponse otherPhoto = photoService.upload(otherBooking, PROVIDER, photo());

        for (List<String> refs : List.of(List.of("https://evil.example/p.jpg"), List.of(otherPhoto.photoRef()))) {
            ApiException ex = assertInstanceOf(ApiException.class, assertThrows(ApiException.class,
                    () -> completionService.markCompleted(bookingId, PROVIDER, new MarkCompletedRequest("Done", refs))));
            assertEquals("INVALID_COMPLETION_PHOTO", ex.getErrorCode());
        }
        assertEquals(BookingStatus.IN_PROGRESS, bookingRepository.findById(bookingId).orElseThrow().getStatus());
        assertTrue(completionRepository.findByBookingId(bookingId).orElseThrow().getPhotoUrls().isEmpty());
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
}
