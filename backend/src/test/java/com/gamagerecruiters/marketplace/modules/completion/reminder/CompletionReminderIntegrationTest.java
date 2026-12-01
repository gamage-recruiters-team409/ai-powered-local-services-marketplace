package com.gamagerecruiters.marketplace.modules.completion.reminder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

/**
 * Real MongoDB (replica set) checks for the WP08 reminders: which bookings are due, who gets each reminder,
 * that each reminder is sent only once (also when two runs overlap), and that bookings outside the windows are left
 * alone. Bookings, completions and reviews are real documents; only WP10's NotificationService is mocked.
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
class CompletionReminderIntegrationTest {

    private static final String CUSTOMER = "it-rem-customer";
    private static final String PROVIDER = "it-rem-provider";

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
    private CompletionReminderService reminders;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private ServiceCompletionRepository completionRepository;

    @Autowired
    private ReviewRepository reviewRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @MockitoBean
    private NotificationService notifications;

    @BeforeEach
    void clean() {
        completionRepository.deleteAll();
        bookingRepository.deleteAll();
        reviewRepository.deleteAll();
        mongoTemplate.remove(new Query(), ReminderClaim.class);
    }

    @AfterEach
    void resetMock() {
        reset(notifications);
    }

    // ------------------------------------------------------------------ helpers

    private String booking(BookingStatus status, Instant slotEnd) {
        Booking booking = new Booking();
        booking.setId("it-" + UUID.randomUUID());
        booking.setRef("BK-IT-" + UUID.randomUUID().toString().substring(0, 8));
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setListingId("it-listing");
        booking.setSlotStart(slotEnd.minus(Duration.ofHours(2)));
        booking.setSlotEnd(slotEnd);
        booking.setStatus(status);
        booking.setCreatedAt(slotEnd.minus(Duration.ofDays(3)));
        booking.setUpdatedAt(slotEnd.minus(Duration.ofDays(3)));
        bookingRepository.save(booking);
        return booking.getId();
    }

    private ServiceCompletion completion(String bookingId, Instant startedAt) {
        ServiceCompletion completion = new ServiceCompletion();
        completion.setBookingId(bookingId);
        completion.setCustomerId(CUSTOMER);
        completion.setProviderId(PROVIDER);
        completion.setStartedAt(startedAt);
        completion.setCreatedAt(startedAt);
        completion.setUpdatedAt(startedAt);
        return completion;
    }

    /**
     * Runs the reminders the way the @Scheduled job does: on a background thread with no HTTP request.
     * (Spring's test framework attaches a mock request to the JUnit thread, and WP05's BookingStatsFacade correctly
     * rejects a request thread without a login, so calling it from the test thread would not match production.)
     */
    private CompletionReminderService.ReminderRun run(Instant now) throws Exception {
        ExecutorService scheduler = Executors.newSingleThreadExecutor();
        try {
            return scheduler.submit(() -> reminders.runOnce(now)).get();
        } finally {
            scheduler.shutdownNow();
        }
    }

    private List<NotificationEvent> sent() {
        ArgumentCaptor<NotificationEvent> events = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notifications, atLeast(0)).notify(events.capture());
        return events.getAllValues();
    }

    private static String describe(NotificationEvent e) {
        return e.type() + "->" + e.recipientUserId();
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("Confirm reminder: customer once at 42 h; not before 42 h; not after confirmation or an issue")
    void confirmReminder() throws Exception {
        Instant now = Instant.now();
        String due = booking(BookingStatus.COMPLETION_PENDING, now.minus(Duration.ofHours(44)));
        ServiceCompletion dueCompletion = completion(due, now.minus(Duration.ofHours(46)));
        dueCompletion.setMarkedCompletedAt(now.minus(Duration.ofHours(43)));
        completionRepository.save(dueCompletion);

        String early = booking(BookingStatus.COMPLETION_PENDING, now.minus(Duration.ofHours(11)));
        ServiceCompletion earlyCompletion = completion(early, now.minus(Duration.ofHours(12)));
        earlyCompletion.setMarkedCompletedAt(now.minus(Duration.ofHours(10)));
        completionRepository.save(earlyCompletion);

        String disputed = booking(BookingStatus.DISPUTED, now.minus(Duration.ofHours(44)));
        ServiceCompletion issue = completion(disputed, now.minus(Duration.ofHours(46)));
        issue.setMarkedCompletedAt(now.minus(Duration.ofHours(43)));
        issue.setIssueRaisedAt(now.minus(Duration.ofHours(2)));
        completionRepository.save(issue);

        assertEquals(1, run(now).confirm());
        assertEquals(0, run(now.plusSeconds(900)).confirm()); // next run: already sent

        List<NotificationEvent> events = sent();
        assertEquals(List.of("COMPLETION_CONFIRM_REMINDER->" + CUSTOMER), events.stream().map(e -> describe(e)).toList());
        assertEquals(due, events.get(0).bookingId());
        assertEquals("COMPLETION_PENDING", events.get(0).data().get("bookingStatus"));
    }

    @Test
    @DisplayName("Provider reminder: still IN_PROGRESS 3 h after the slot ended -> provider once; not earlier")
    void providerCompleteReminder() throws Exception {
        Instant now = Instant.now();
        String late = booking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(4)));
        completionRepository.save(completion(late, now.minus(Duration.ofHours(6))));
        String recent = booking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(1)));
        completionRepository.save(completion(recent, now.minus(Duration.ofHours(3))));

        assertEquals(1, run(now).providerComplete());
        assertEquals(0, run(now).providerComplete());

        List<NotificationEvent> events = sent();
        assertEquals(1, events.size());
        assertEquals("PROVIDER_COMPLETE_REMINDER->" + PROVIDER, describe(events.get(0)));
        assertEquals(late, events.get(0).bookingId());
    }

    @Test
    @DisplayName("Not-started reminder: still CONFIRMED 24 h after the slot -> customer and provider once; not too early or too old")
    void notStartedReminder() throws Exception {
        Instant now = Instant.now();
        String due = booking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(25)));
        booking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(2)));   // too early
        booking(BookingStatus.CONFIRMED, now.minus(Duration.ofDays(10)));   // outside the 7-day window

        assertEquals(2, run(now).notStarted());
        assertEquals(0, run(now).notStarted());

        List<NotificationEvent> events = sent();
        assertEquals(Set.of("BOOKING_NOT_STARTED_REMINDER->" + CUSTOMER, "BOOKING_NOT_STARTED_REMINDER->" + PROVIDER),
                events.stream().map(e -> describe(e)).collect(Collectors.toSet()));
        assertTrue(events.stream().allMatch(e -> due.equals(e.bookingId())));
    }

    @Test
    @DisplayName("Review invitation: customer once 1 h after completion; not when already reviewed or too soon")
    void reviewInvitation() throws Exception {
        Instant now = Instant.now();
        String invite = booking(BookingStatus.COMPLETED, now.minus(Duration.ofHours(5)));
        ServiceCompletion done = completion(invite, now.minus(Duration.ofHours(7)));
        done.setMarkedCompletedAt(now.minus(Duration.ofHours(4)));
        done.setConfirmedAt(now.minus(Duration.ofHours(2)));
        completionRepository.save(done);

        String reviewed = booking(BookingStatus.COMPLETED, now.minus(Duration.ofHours(5)));
        ServiceCompletion reviewedDone = completion(reviewed, now.minus(Duration.ofHours(7)));
        reviewedDone.setConfirmedAt(now.minus(Duration.ofHours(2)));
        completionRepository.save(reviewedDone);
        Review review = new Review();
        review.setBookingId(reviewed);
        review.setCustomerId(CUSTOMER);
        review.setProviderId(PROVIDER);
        review.setRating(5);
        review.setStatus(ReviewStatus.PUBLISHED);
        review.setCreatedAt(now.minus(Duration.ofHours(1)));
        reviewRepository.save(review);

        String justNow = booking(BookingStatus.COMPLETED, now.minus(Duration.ofHours(1)));
        ServiceCompletion fresh = completion(justNow, now.minus(Duration.ofHours(3)));
        fresh.setConfirmedAt(now.minus(Duration.ofMinutes(10)));
        completionRepository.save(fresh);

        assertEquals(1, run(now).reviewInvitation());
        assertEquals(0, run(now).reviewInvitation());

        List<NotificationEvent> events = sent();
        assertEquals(List.of("REVIEW_INVITATION->" + CUSTOMER), events.stream().map(e -> describe(e)).toList());
        assertEquals(invite, events.get(0).bookingId());
    }

    @Test
    @DisplayName("Two runs at the same time (two instances): every reminder is still sent exactly once")
    void overlappingRunsSendOnce() throws Exception {
        Instant now = Instant.now();
        for (int i = 0; i < 5; i++) {
            booking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(30 + i)));
            String pending = booking(BookingStatus.COMPLETION_PENDING, now.minus(Duration.ofHours(45)));
            ServiceCompletion marked = completion(pending, now.minus(Duration.ofHours(47)));
            marked.setMarkedCompletedAt(now.minus(Duration.ofHours(43)));
            completionRepository.save(marked);
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<CompletionReminderService.ReminderRun>> runs =
                    List.of(() -> reminders.runOnce(now), () -> reminders.runOnce(now));
            int total = 0;
            for (Future<CompletionReminderService.ReminderRun> f : pool.invokeAll(runs)) {
                total += f.get().total();
            }
            assertEquals(15, total); // 5 x 2 not-started + 5 confirm
        } finally {
            pool.shutdownNow();
        }

        List<String> keys = new ArrayList<>();
        for (NotificationEvent e : sent()) {
            keys.add(e.type() + ":" + e.bookingId() + ":" + e.recipientUserId());
        }
        assertEquals(15, keys.size());
        assertEquals(15, Set.copyOf(keys).size());
        assertEquals(15, mongoTemplate.count(new Query(), ReminderClaim.class));
    }
}
