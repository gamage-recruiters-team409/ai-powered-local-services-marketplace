package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.mockito.InOrder;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingConversationSyncJob.Outcome;
import com.gamagerecruiters.marketplace.modules.messaging.service.BookingConversationLinkService;

/**
 * WP05 → WP06 conversation hand-over against a real MongoDB (Testcontainers): saved with the booking, tried after
 * commit, retried with back-off after a temporary messaging failure, cleared once accepted, safe to repeat.
 * Requires Docker; skip with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest(properties = "booking.conversation-sync.enabled=false")
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class BookingConversationSyncJobMongoIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-08T04:00:00Z");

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
        if (mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    private BookingConversationLinkService links;
    private ObjectProvider<BookingConversationLinkService> provider;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mongoTemplate.remove(new Query(), Booking.class);
        links = mock(BookingConversationLinkService.class);
        provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(links);
    }

    private BookingConversationSyncJob jobAt(Instant now) {
        return new BookingConversationSyncJob(mongoTemplate, provider, Clock.fixed(now, ZoneOffset.UTC), true);
    }

    /** A new booking as WP05 saves it: the link to hand over is part of the same insert. */
    private Booking newBooking(String seriesId) {
        Booking b = new Booking();
        b.setRef("BK-SYNC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        b.setCustomerId("cust-1");
        b.setProviderId("prov-1");
        b.setListingId("lst-1");
        b.setSeriesId(seriesId);
        b.setSlotStart(NOW.plus(Duration.ofDays(2)));
        b.setSlotEnd(NOW.plus(Duration.ofDays(2)).plus(Duration.ofHours(2)));
        b.setDurationMinutes(120);
        b.setStatus(BookingStatus.PENDING_PROVIDER);
        b.setCreatedAt(NOW);
        b.setUpdatedAt(NOW);
        b.setTimeline(new ArrayList<>());
        b.setPriceSnapshot(new BookingPriceSnapshot("Cleaning", "cat-1", "FIXED", new BigDecimal("1000.00"),
                List.of(), new BigDecimal("1000.00"), "LKR", new BigDecimal("0.10"), 120, NOW));
        b.requestConversationLink(NOW);
        return mongoTemplate.insert(b);
    }

    private Booking stored(String id) {
        return mongoTemplate.findById(id, Booking.class);
    }

    @Test
    @DisplayName("Messaging down at creation → booking kept, link still saved; retried after back-off and then cleared")
    void temporaryFailureThenRecovery() {
        Booking booking = newBooking(null);
        doThrow(new IllegalStateException("messaging down")).doNothing().when(links)
                .linkBookingToConversation(booking.getId(), null, "lst-1", "cust-1", "prov-1");

        assertThat(jobAt(NOW).syncNow(booking.getId())).isEqualTo(Outcome.FAILED);

        Booking afterFailure = stored(booking.getId());
        assertThat(afterFailure.getStatus()).isEqualTo(BookingStatus.PENDING_PROVIDER);
        assertThat(afterFailure.getConversationLinkPending()).isTrue();
        assertThat(afterFailure.getConversationSyncAttempts()).isEqualTo(1);
        assertThat(afterFailure.getConversationSyncNextAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
        // Evidence: WP06 retention can see that this customer–provider chat belongs to a booking.
        assertThat(bookingRepository.existsByCustomerIdAndProviderIdAndConversationLinkPendingTrue("cust-1", "prov-1"))
                .isTrue();

        // Not due yet: the back-off is respected.
        assertThat(jobAt(NOW.plusSeconds(30)).run().done()).isZero();

        BookingConversationSyncJob.Result recovered = jobAt(NOW.plus(Duration.ofMinutes(2))).run();

        assertThat(recovered.done()).isEqualTo(1);
        Booking done = stored(booking.getId());
        assertThat(done.getConversationLinkPending()).isNull();
        assertThat(done.getConversationSyncAttempts()).isNull();
        assertThat(done.getConversationSyncNextAttemptAt()).isNull();
        assertThat(bookingRepository.existsByCustomerIdAndProviderIdAndConversationLinkPendingTrue("cust-1", "prov-1"))
                .isFalse();
        verify(links, times(2)).linkBookingToConversation(booking.getId(), null, "lst-1", "cust-1", "prov-1");
    }

    @Test
    @DisplayName("After success, repeated runs and a repeated immediate try call messaging no more (no duplicate link / marker)")
    void retrySafe() {
        Booking booking = newBooking(null);

        assertThat(jobAt(NOW).syncNow(booking.getId())).isEqualTo(Outcome.DONE);
        assertThat(jobAt(NOW).syncNow(booking.getId())).isEqualTo(Outcome.NOTHING_TO_DO);
        assertThat(jobAt(NOW.plus(Duration.ofHours(1))).run().done()).isZero();

        verify(links, times(1)).linkBookingToConversation(any(), any(), any(), any(), any());
        verifyNoMoreInteractions(links);
    }

    @Test
    @DisplayName("Completed while messaging was down → link first, then retention start with the saved completion time")
    void completionAfterLink() {
        Booking booking = newBooking("series-1");
        doThrow(new IllegalStateException("down")).when(links)
                .linkBookingToConversation(any(), any(), any(), any(), any());
        jobAt(NOW).syncNow(booking.getId());

        Booking saved = stored(booking.getId());
        saved.setStatus(BookingStatus.COMPLETION_PENDING);
        Instant completedAt = NOW.plus(Duration.ofDays(3));
        saved.changeStatus(BookingStatus.COMPLETED, "cust-1", null, completedAt);
        mongoTemplate.save(saved);
        assertThat(stored(booking.getId()).getConversationCompletionPending()).isTrue();

        doNothing().when(links).linkBookingToConversation(any(), any(), any(), any(), any());
        assertThat(jobAt(completedAt).syncNow(booking.getId())).isEqualTo(Outcome.DONE);

        InOrder order = inOrder(links);
        order.verify(links, times(2)).linkBookingToConversation(booking.getId(), "series-1", "lst-1", "cust-1",
                "prov-1");
        order.verify(links).recordBookingCompleted(booking.getId(), completedAt);
        Booking done = stored(booking.getId());
        assertThat(done.getConversationLinkPending()).isNull();
        assertThat(done.getConversationCompletionPending()).isNull();
        assertThat(done.getConversationCompletedAt()).isEqualTo(completedAt);
    }

    @Test
    @DisplayName("Completion fails after the link worked → only the completion is retried")
    void partialSuccess() {
        Booking booking = newBooking(null);
        booking.setStatus(BookingStatus.COMPLETION_PENDING);
        booking.changeStatus(BookingStatus.COMPLETED, "system", null, NOW);
        mongoTemplate.save(booking);
        doThrow(new IllegalStateException("down")).doNothing().when(links).recordBookingCompleted(booking.getId(), NOW);

        assertThat(jobAt(NOW).syncNow(booking.getId())).isEqualTo(Outcome.FAILED);
        Booking half = stored(booking.getId());
        assertThat(half.getConversationLinkPending()).isNull();
        assertThat(half.getConversationCompletionPending()).isTrue();

        assertThat(jobAt(NOW.plus(Duration.ofMinutes(5))).run().done()).isEqualTo(1);
        verify(links, times(1)).linkBookingToConversation(any(), any(), any(), any(), any());
        verify(links, times(2)).recordBookingCompleted(booking.getId(), NOW);
        assertThat(stored(booking.getId()).hasConversationSyncPending()).isFalse();
    }

    @Test
    @DisplayName("Messaging service cannot be resolved → counted and retried; not registered at all → waits, not counted")
    void serviceResolution() {
        Booking booking = newBooking(null);
        when(provider.getIfAvailable()).thenThrow(new BeanCreationException("messaging"));

        assertThat(jobAt(NOW).syncNow(booking.getId())).isEqualTo(Outcome.FAILED);
        assertThat(stored(booking.getId()).getConversationSyncAttempts()).isEqualTo(1);

        org.mockito.Mockito.reset(provider);
        when(provider.getIfAvailable()).thenReturn(null);
        BookingConversationSyncJob.Result waiting = jobAt(NOW.plus(Duration.ofMinutes(2))).run();

        assertThat(waiting.waiting()).isEqualTo(1);
        assertThat(stored(booking.getId()).getConversationSyncAttempts()).isEqualTo(1);
        assertThat(stored(booking.getId()).getConversationLinkPending()).isTrue();
        verifyNoInteractions(links);
    }

    @Test
    @DisplayName("Back-off: 1 min, doubling, at most 6 h")
    void backOff() {
        assertThat(BookingConversationSyncJob.retryDelay(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(BookingConversationSyncJob.retryDelay(4)).isEqualTo(Duration.ofMinutes(8));
        assertThat(BookingConversationSyncJob.retryDelay(30)).isEqualTo(Duration.ofHours(6));
        verify(links, never()).recordBookingCompleted(any(), any());
    }
}
