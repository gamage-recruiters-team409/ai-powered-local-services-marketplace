package com.gamagerecruiters.marketplace.modules.completion.reminder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;

import java.time.Duration;
import java.time.Instant;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionNotifier;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationDelivery;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

/**
 * Real MongoDB (replica set) checks for the WP08 reminders: which bookings are due, who gets each reminder, that
 * each reminder is delivered only once (also when two runs overlap), recovery after a failed or interrupted delivery
 * (TL review F1) and forward progress when there are more candidates than one run processes (TL review F2).
 * Bookings, completions, reviews, users and notifications are real documents; WP06's real NotificationService saves
 * the notifications (a spy only injects failures where a test says so).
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

    @Autowired
    private BookingFacade bookingFacade;

    @Autowired
    private BookingStatsFacade bookingStats;

    @Autowired
    private ReminderClaims claims;

    @Autowired
    private ReminderCursors cursors;

    @Autowired
    private CompletionNotifier notifier;

    @MockitoSpyBean
    private NotificationService notifications;

    @BeforeEach
    void clean() {
        completionRepository.deleteAll();
        bookingRepository.deleteAll();
        reviewRepository.deleteAll();
        mongoTemplate.remove(new Query(), ReminderClaim.class);
        mongoTemplate.remove(new Query(), ReminderCursor.class);
        mongoTemplate.remove(new Query(), Notification.class); // documents only; WP06's indexes stay
        user(CUSTOMER, Role.CUSTOMER, UserStatus.ACTIVE);
        user(PROVIDER, Role.PROVIDER, UserStatus.ACTIVE);
    }

    // ------------------------------------------------------------------ helpers

    private void user(String id, Role role, UserStatus status) {
        User user = new User();
        user.setId(id);
        user.setName(id);
        user.setEmail(id + "@example.test");
        user.setRole(role);
        user.setStatus(status);
        user.setCreatedAt(Instant.now());
        mongoTemplate.save(user);
    }

    private String booking(BookingStatus status, Instant slotEnd) {
        mongoTemplate.insert(newBooking(status, slotEnd));
        return lastBookingId;
    }

    private String lastBookingId;

    private Booking newBooking(BookingStatus status, Instant slotEnd) {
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
        lastBookingId = booking.getId();
        return booking;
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

    /** A completion waiting for the customer: marked completed 43 h before {@code now} (confirm reminder due). */
    private ServiceCompletion awaitingConfirmation(Instant now, Duration markedAgo) {
        String bookingId = booking(BookingStatus.COMPLETION_PENDING, now.minus(markedAgo).minus(Duration.ofHours(1)));
        ServiceCompletion completion = completion(bookingId, now.minus(markedAgo).minus(Duration.ofHours(3)));
        completion.setMarkedCompletedAt(now.minus(markedAgo));
        return completionRepository.save(completion);
    }

    /**
     * Runs the reminders the way the @Scheduled job does: on a background thread with no HTTP request.
     * (Spring's test framework attaches a mock request to the JUnit thread, and WP05's BookingStatsFacade correctly
     * rejects a request thread without a login, so calling it from the test thread would not match production.)
     */
    private CompletionReminderService.ReminderRun run(Instant now) throws Exception {
        return run(reminders, now);
    }

    private CompletionReminderService.ReminderRun run(CompletionReminderService service, Instant now) throws Exception {
        ExecutorService scheduler = Executors.newSingleThreadExecutor();
        try {
            return scheduler.submit(() -> service.runOnce(now)).get();
        } finally {
            scheduler.shutdownNow();
        }
    }

    /** A reminder service that processes at most {@code pageSize x maxPages} candidates per step and run. */
    private CompletionReminderService limited(int pageSize, int maxPages) {
        return new CompletionReminderService(mongoTemplate, bookingFacade, bookingStats, reviewRepository, claims,
                cursors, notifier, pageSize, maxPages);
    }

    /** Reminder notifications saved by WP06 (delivery key present). */
    private List<Notification> delivered() {
        return mongoTemplate.find(new Query(Criteria.where("deliveryKey").exists(true)), Notification.class);
    }

    private static String describe(Notification n) {
        return n.getType() + "->" + n.getUserId();
    }

    private ReminderClaim claim(NotificationType type, String bookingId, String recipient) {
        return mongoTemplate.findById(ReminderClaim.idOf(type, bookingId, recipient), ReminderClaim.class);
    }

    // ------------------------------------------------------------------ timing rules

    @Test
    @DisplayName("Confirm reminder: customer once at 42 h; not before 42 h; not after confirmation or an issue")
    void confirmReminder() throws Exception {
        Instant now = Instant.now();
        ServiceCompletion due = awaitingConfirmation(now, Duration.ofHours(43));
        awaitingConfirmation(now, Duration.ofHours(10)); // too early

        String disputed = booking(BookingStatus.DISPUTED, now.minus(Duration.ofHours(44)));
        ServiceCompletion issue = completion(disputed, now.minus(Duration.ofHours(46)));
        issue.setMarkedCompletedAt(now.minus(Duration.ofHours(43)));
        issue.setIssueRaisedAt(now.minus(Duration.ofHours(2)));
        completionRepository.save(issue);

        assertEquals(1, run(now).confirm());
        assertEquals(0, run(now.plusSeconds(900)).confirm()); // next run: already delivered

        List<Notification> saved = delivered();
        assertEquals(List.of("COMPLETION_CONFIRM_REMINDER->" + CUSTOMER), saved.stream().map(n -> describe(n)).toList());
        assertEquals(due.getBookingId(), saved.get(0).getBookingId());
        assertEquals("COMPLETION_PENDING", saved.get(0).getData().get("bookingStatus"));
        assertEquals(ReminderClaimStatus.SENT,
                claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER).getStatus());
        assertNotNull(completionRepository.findById(due.getId()).orElseThrow().getConfirmReminderDoneAt());
    }

    @Test
    @DisplayName("Provider reminder: still IN_PROGRESS 3 h after the slot ended -> provider once; not earlier")
    void providerCompleteReminder() throws Exception {
        Instant now = Instant.now();
        String late = booking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(4)));
        completionRepository.save(completion(late, now.minus(Duration.ofHours(6))));
        String recent = booking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(1)));
        ServiceCompletion notYet = completionRepository.save(completion(recent, now.minus(Duration.ofHours(3))));

        assertEquals(1, run(now).providerComplete());
        assertEquals(0, run(now).providerComplete());

        List<Notification> saved = delivered();
        assertEquals(1, saved.size());
        assertEquals("PROVIDER_COMPLETE_REMINDER->" + PROVIDER, describe(saved.get(0)));
        assertEquals(late, saved.get(0).getBookingId());
        // Not due yet: stays a candidate and is reminded once it is due
        assertNull(completionRepository.findById(notYet.getId()).orElseThrow().getProviderCompleteReminderDoneAt());
        assertEquals(1, run(now.plus(Duration.ofHours(3))).providerComplete());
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

        List<Notification> saved = delivered();
        assertEquals(Set.of("BOOKING_NOT_STARTED_REMINDER->" + CUSTOMER, "BOOKING_NOT_STARTED_REMINDER->" + PROVIDER),
                saved.stream().map(n -> describe(n)).collect(Collectors.toSet()));
        assertTrue(saved.stream().allMatch(n -> due.equals(n.getBookingId())));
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
        reviewedDone = completionRepository.save(reviewedDone);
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

        List<Notification> saved = delivered();
        assertEquals(List.of("REVIEW_INVITATION->" + CUSTOMER), saved.stream().map(n -> describe(n)).toList());
        assertEquals(invite, saved.get(0).getBookingId());
        // Already reviewed: no longer needed, so it leaves the candidate query
        assertNotNull(completionRepository.findById(reviewedDone.getId()).orElseThrow().getReviewInvitationDoneAt());
    }

    // ------------------------------------------------------------------ F1: recoverable delivery

    @Test
    @DisplayName("F1: notification save fails -> not counted, claim stays PENDING with backoff, delivered by a later run")
    void failedDeliveryIsRetried() throws Exception {
        Instant now = Instant.now();
        ServiceCompletion due = awaitingConfirmation(now, Duration.ofHours(43));
        doReturn(NotificationDelivery.FAILED).doCallRealMethod().when(notifications).deliverOnce(any(), any());

        assertEquals(0, run(now).confirm());
        ReminderClaim pending = claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER);
        assertEquals(ReminderClaimStatus.PENDING, pending.getStatus());
        assertEquals("FAILED", pending.getLastOutcome());
        assertEquals(1, pending.getAttempts());
        assertTrue(delivered().isEmpty());
        assertNull(completionRepository.findById(due.getId()).orElseThrow().getConfirmReminderDoneAt());

        // Still inside the 10-minute backoff: not attempted again
        assertEquals(0, run(now.plus(Duration.ofMinutes(5))).confirm());
        assertTrue(delivered().isEmpty());

        // After the backoff: delivered once and counted
        assertEquals(1, run(now.plus(Duration.ofMinutes(11))).confirm());
        assertEquals(1, delivered().size());
        ReminderClaim sent = claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER);
        assertEquals(ReminderClaimStatus.SENT, sent.getStatus());
        assertEquals(2, sent.getAttempts());
        assertNotNull(completionRepository.findById(due.getId()).orElseThrow().getConfirmReminderDoneAt());
        assertEquals(0, run(now.plus(Duration.ofMinutes(30))).confirm());
        assertEquals(1, delivered().size());
    }

    @Test
    @DisplayName("F1: run stopped after claiming, before delivery -> retried after the lease, delivered once")
    void interruptedBeforeDeliveryIsRetried() throws Exception {
        Instant now = Instant.now();
        ServiceCompletion due = awaitingConfirmation(now, Duration.ofHours(43));
        // A previous run claimed the reminder and stopped (no notification was saved)
        assertTrue(claims.acquire(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER, now)
                .acquired());

        assertEquals(0, run(now.plus(Duration.ofMinutes(1))).confirm()); // lease still held
        assertTrue(delivered().isEmpty());

        assertEquals(1, run(now.plus(ReminderClaims.LEASE).plus(Duration.ofMinutes(1))).confirm());
        assertEquals(1, delivered().size());
        assertEquals(ReminderClaimStatus.SENT,
                claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER).getStatus());
    }

    @Test
    @DisplayName("F1: run stopped after WP06 saved the notification -> retry finds it (ALREADY_DELIVERED), no duplicate, not counted again")
    void interruptedAfterSaveIsNotDuplicated() throws Exception {
        Instant now = Instant.now();
        ServiceCompletion due = awaitingConfirmation(now, Duration.ofHours(43));
        ReminderClaim held = claims.acquire(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER,
                now).claim();
        // The notification was saved, then the run stopped before recording the outcome
        assertEquals(NotificationDelivery.DELIVERED, notifier.reminder(NotificationType.COMPLETION_CONFIRM_REMINDER,
                CUSTOMER, due.getBookingId(), BookingStatus.COMPLETION_PENDING, null, held.getId()));
        assertEquals(ReminderClaimStatus.PENDING,
                claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER).getStatus());

        assertEquals(0, run(now.plus(ReminderClaims.LEASE).plus(Duration.ofMinutes(1))).confirm());

        assertEquals(1, delivered().size());
        ReminderClaim sent = claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER);
        assertEquals(ReminderClaimStatus.SENT, sent.getStatus());
        assertEquals("ALREADY_DELIVERED", sent.getLastOutcome());
        assertNotNull(completionRepository.findById(due.getId()).orElseThrow().getConfirmReminderDoneAt());
    }

    @Test
    @DisplayName("F1: inactive recipient -> SKIPPED (no retry), nothing saved, not counted")
    void inactiveRecipientIsSkipped() throws Exception {
        Instant now = Instant.now();
        user(CUSTOMER, Role.CUSTOMER, UserStatus.SUSPENDED);
        ServiceCompletion due = awaitingConfirmation(now, Duration.ofHours(43));

        assertEquals(0, run(now).confirm());
        assertEquals(ReminderClaimStatus.SKIPPED,
                claim(NotificationType.COMPLETION_CONFIRM_REMINDER, due.getBookingId(), CUSTOMER).getStatus());
        assertTrue(delivered().isEmpty());
        assertNotNull(completionRepository.findById(due.getId()).orElseThrow().getConfirmReminderDoneAt());
    }

    @Test
    @DisplayName("F1: two runs at the same time (two instances) -> every reminder saved exactly once, counts match")
    void overlappingRunsDeliverOnce() throws Exception {
        Instant now = Instant.now();
        List<Booking> confirmed = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            confirmed.add(newBooking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(30 + i))));
            awaitingConfirmation(now, Duration.ofHours(43));
        }
        mongoTemplate.insertAll(confirmed);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<CompletionReminderService.ReminderRun>> runs =
                    List.of(() -> reminders.runOnce(now), () -> reminders.runOnce(now));
            int total = 0;
            for (Future<CompletionReminderService.ReminderRun> f : pool.invokeAll(runs)) {
                total += f.get().total();
            }
            assertEquals(15, total); // 5 x 2 not-started + 5 confirm, counted once across both runs
        } finally {
            pool.shutdownNow();
        }

        List<Notification> saved = delivered();
        assertEquals(15, saved.size());
        assertEquals(15, saved.stream().map(Notification::getDeliveryKey).collect(Collectors.toSet()).size());
        assertEquals(15, mongoTemplate.count(new Query(Criteria.where("status").is(ReminderClaimStatus.SENT)),
                ReminderClaim.class));
    }

    // ------------------------------------------------------------------ F2: forward progress

    @Test
    @DisplayName("F2: more than 200 older ineligible overdue bookings do not hide a newer eligible CONFIRMED booking")
    void notStartedReachesNewerBookingsBehindOlderIneligibleOnes() throws Exception {
        Instant now = Instant.now();
        List<Booking> older = new java.util.ArrayList<>();
        for (int i = 0; i < 210; i++) {
            older.add(newBooking(BookingStatus.CONFIRMED, now.minus(Duration.ofDays(20)).plusSeconds(i))); // too old
            older.add(newBooking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofDays(2)).plusSeconds(i)));  // started
        }
        mongoTemplate.insertAll(older);
        String eligible = booking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(30)));

        assertEquals(2, run(now).notStarted());
        assertTrue(delivered().stream().allMatch(n -> eligible.equals(n.getBookingId())));
    }

    @Test
    @DisplayName("F2: more completion candidates than one run may process -> later runs continue and reach all of them")
    void completionCandidatesBeyondTheLimitAreReachedByLaterRuns() throws Exception {
        Instant now = Instant.now();
        for (int i = 0; i < 10; i++) {
            awaitingConfirmation(now, Duration.ofHours(43).plusMinutes(i));
        }
        CompletionReminderService small = limited(2, 2); // 4 candidates per run

        assertEquals(4, run(small, now).confirm());
        assertEquals(4, run(small, now).confirm());
        assertEquals(2, run(small, now).confirm());
        assertEquals(0, run(small, now).confirm());
        assertEquals(10, delivered().size());
        assertEquals(10, delivered().stream().map(Notification::getBookingId).collect(Collectors.toSet()).size());
    }

    @Test
    @DisplayName("F2: earlier candidates that are already claimed or not due yet do not block newer eligible reminders")
    void earlierClaimedOrNotDueCandidatesDoNotBlockNewerOnes() throws Exception {
        Instant now = Instant.now();
        CompletionReminderService small = limited(2, 2); // 4 candidates per run

        // 5 older confirm candidates whose reminders were already delivered (claims SENT, completions not yet marked)
        for (int i = 0; i < 5; i++) {
            ServiceCompletion old = awaitingConfirmation(now, Duration.ofHours(47).minusMinutes(i));
            ReminderClaim held = claims.acquire(NotificationType.COMPLETION_CONFIRM_REMINDER, old.getBookingId(),
                    CUSTOMER, now).claim();
            claims.finish(held, NotificationDelivery.DELIVERED, now);
        }
        // 3 newer, eligible ones
        Set<String> newer = new java.util.HashSet<>();
        for (int i = 0; i < 3; i++) {
            newer.add(awaitingConfirmation(now, Duration.ofHours(43).plusMinutes(i)).getBookingId());
        }
        // Provider reminders: 5 older started bookings not due yet (slot still running), 1 newer due one
        for (int i = 0; i < 5; i++) {
            String running = booking(BookingStatus.IN_PROGRESS, now.plus(Duration.ofHours(2)));
            completionRepository.save(completion(running, now.minus(Duration.ofHours(10)).plusSeconds(i)));
        }
        String late = booking(BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(4)));
        completionRepository.save(completion(late, now.minus(Duration.ofHours(5))));

        int confirm = 0;
        int provider = 0;
        for (int i = 0; i < 4; i++) {
            CompletionReminderService.ReminderRun r = run(small, now);
            confirm += r.confirm();
            provider += r.providerComplete();
        }
        assertEquals(3, confirm);
        assertEquals(1, provider);
        Set<String> reminded = delivered().stream()
                .filter(n -> n.getType() == NotificationType.COMPLETION_CONFIRM_REMINDER)
                .map(Notification::getBookingId).collect(Collectors.toSet());
        assertEquals(newer, reminded);
        assertTrue(delivered().stream().anyMatch(n -> n.getType() == NotificationType.PROVIDER_COMPLETE_REMINDER
                && late.equals(n.getBookingId())));
        // The already-delivered ones were marked done and left the candidate query
        assertEquals(8, mongoTemplate.count(new Query(Criteria.where("confirmReminderDoneAt").ne(null)),
                ServiceCompletion.class));
    }

    @Test
    @DisplayName("F2: not-started step pages through WP05's filtered query across runs")
    void notStartedContinuesAcrossRuns() throws Exception {
        Instant now = Instant.now();
        for (int i = 0; i < 5; i++) {
            booking(BookingStatus.CONFIRMED, now.minus(Duration.ofHours(30 + i)));
        }
        CompletionReminderService small = limited(2, 1); // 2 bookings (4 reminders) per run

        assertEquals(4, run(small, now).notStarted());
        assertEquals(4, run(small, now).notStarted());
        assertEquals(2, run(small, now).notStarted());
        assertEquals(10, delivered().size());
        assertEquals(0, run(small, now).notStarted());
    }
}
