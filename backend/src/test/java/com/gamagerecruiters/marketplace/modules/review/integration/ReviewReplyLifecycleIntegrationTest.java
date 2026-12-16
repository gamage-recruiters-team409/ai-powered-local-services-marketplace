package com.gamagerecruiters.marketplace.modules.review.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.ProviderReplyRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationScorer;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewAtomicUpdates;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewNotifier;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewService;

/**
 * Real MongoDB checks for the provider reply lifecycle (PR #115 review):
 * <ul>
 *   <li>F1 – the customer gets REVIEW_REPLY_POSTED once per reply, through edits, holds and moderator approvals;</li>
 *   <li>F2 – the atomic reply update never overwrites or un-hides a reply a moderator has hidden, also when the
 *       moderator and the provider act at the same moment.</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "true")
class ReviewReplyLifecycleIntegrationTest {

    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final String MODERATOR = "mod-1";
    private static final String CLEAN = "Thank you for your feedback";
    private static final String FLAGGED = "Call me on 0771234567";
    private static final int ROUNDS = 10;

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
    private ReviewRepository reviewRepository;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private ReviewModerationService moderationService;

    @Autowired
    private ReviewAtomicUpdates reviewUpdates;

    /** The real notifier, observed to count REVIEW_REPLY_POSTED per review. */
    @MockitoSpyBean
    private ReviewNotifier reviewNotifier;

    /** AI-004 is not called in these tests; only the rule-based checks (contact details) hold a reply. */
    @MockitoBean
    private ReviewModerationScorer scorer;

    @BeforeEach
    void clean() {
        reviewRepository.deleteAll();
    }

    @AfterEach
    void resetNotifier() {
        reset(reviewNotifier);
    }

    private Review published(String bookingId) {
        Review review = new Review();
        review.setBookingId(bookingId);
        review.setListingId("listing-1");
        review.setProviderId(PROVIDER);
        review.setCustomerId(CUSTOMER);
        review.setRating(4);
        review.setComment("Comment " + bookingId);
        review.setStatus(ReviewStatus.PUBLISHED);
        review.setCreatedAt(Instant.now().minus(Duration.ofHours(1)));
        review.setUpdatedAt(review.getCreatedAt());
        return reviewRepository.save(review);
    }

    private Review stored(String reviewId) {
        return reviewRepository.findById(reviewId).orElseThrow();
    }

    private long rev(String reviewId) {
        return stored(reviewId).getModerationRevision();
    }

    private void reply(String reviewId, String text) {
        reviewService.replyToReview(PROVIDER, reviewId, new ProviderReplyRequest(text));
    }

    private void approve(String reviewId) {
        moderationService.approveReply(MODERATOR, reviewId, null, rev(reviewId));
    }

    private void assertNotifiedTimes(String reviewId, int times) {
        verify(reviewNotifier, times(times)).replyPosted(argThat(r -> reviewId.equals(r.getId())));
    }

    private static void assertCode(Exception ex, String code) {
        assertEquals(code, assertInstanceOf(ApiException.class, ex).getErrorCode());
    }

    // ------------------------------------------------------------------ F1: one notification per reply

    @Test
    @DisplayName("F1: public -> held (edit) -> public (edit): the customer is notified once")
    void publicHeldPublicByEditNotifiesOnce() {
        String id = published("b1").getId();

        reply(id, CLEAN);
        assertNotifiedTimes(id, 1);
        Instant notifiedAt = stored(id).getProviderReply().getCustomerNotifiedAt();
        assertNotNull(notifiedAt);

        reply(id, FLAGGED);
        assertTrue(stored(id).getProviderReply().isAwaitingModeration());
        reply(id, CLEAN + " - updated");

        ProviderReply after = stored(id).getProviderReply();
        assertFalse(after.isAwaitingModeration());
        assertEquals(CLEAN + " - updated", after.getText());
        assertEquals(notifiedAt, after.getCustomerNotifiedAt());
        assertNotifiedTimes(id, 1);
    }

    @Test
    @DisplayName("F1: public -> held (edit) -> approved by a moderator: the customer is notified once")
    void publicHeldApprovedNotifiesOnce() {
        String id = published("b2").getId();

        reply(id, CLEAN);
        reply(id, FLAGGED);
        approve(id);

        ProviderReply after = stored(id).getProviderReply();
        assertFalse(after.isAwaitingModeration());
        assertEquals(FLAGGED, after.getText());
        assertNotifiedTimes(id, 1);
    }

    @Test
    @DisplayName("F1: held first -> approved: notified once on approval, never again after later edits and approvals")
    void heldFirstApprovedNotifiesOnceForever() {
        String id = published("b3").getId();

        reply(id, FLAGGED);
        assertNotifiedTimes(id, 0);
        assertNull(stored(id).getProviderReply().getCustomerNotifiedAt());

        approve(id);
        assertNotifiedTimes(id, 1);

        reply(id, CLEAN);
        reply(id, FLAGGED);
        approve(id);
        reply(id, CLEAN + " again");
        assertNotifiedTimes(id, 1);
    }

    @Test
    @DisplayName("F1: held first -> edited into clean text: notified once (the first time it is public)")
    void heldFirstEditedCleanNotifiesOnce() {
        String id = published("b4").getId();

        reply(id, FLAGGED);
        assertNotifiedTimes(id, 0);
        reply(id, CLEAN);
        assertNotifiedTimes(id, 1);
        assertNotNull(stored(id).getProviderReply().getCustomerNotifiedAt());
    }

    @Test
    @DisplayName("F1: only one caller can record the notification; a second claim matches nothing")
    void notificationClaimWinsOnce() {
        String id = published("b5").getId();
        reply(id, CLEAN);

        assertTrue(reviewUpdates.claimReplyNotification(id, Instant.now()).isEmpty());
    }

    @Test
    @DisplayName("F1 gap: an edit between the first reply's write and its claim still leads to exactly one notification")
    void editBetweenFirstWriteAndClaimNotifiesOnce() {
        String id = published("b7").getId();
        // Request A has written its first public reply but has not claimed the notification yet
        ProviderReply first = new ProviderReply();
        first.setText(CLEAN);
        first.setRepliedAt(Instant.now());
        first.setNotificationTracked(true);
        assertTrue(reviewUpdates.applyProviderReply(id, PROVIDER, first, null, Instant.now()).isPresent());
        assertNull(stored(id).getProviderReply().getCustomerNotifiedAt());

        // Request B edits the reply in that interval: it must not mark the reply as already notified
        reply(id, CLEAN + " - edited");
        assertNotifiedTimes(id, 1);
        assertNotNull(stored(id).getProviderReply().getCustomerNotifiedAt());

        // Request A now tries its claim: already recorded, so it sends nothing
        assertTrue(reviewUpdates.claimReplyNotification(id, Instant.now()).isEmpty());
        assertNotifiedTimes(id, 1);
    }

    @Test
    @DisplayName("F1 gap: first reply and an edit at the same moment (10 rounds): the customer is always notified exactly once")
    void concurrentFirstReplyAndEditNotifyExactlyOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < ROUNDS; i++) {
                final int round = i;
                String id = published("first-" + round).getId();
                CountDownLatch start = new CountDownLatch(1);

                Future<Boolean> first = pool.submit(attempt(start, () -> reply(id, CLEAN)));
                Future<Boolean> edit = pool.submit(attempt(start, () -> reply(id, "Edited " + round)));
                start.countDown();
                boolean firstOk = first.get(30, TimeUnit.SECONDS);
                boolean editOk = edit.get(30, TimeUnit.SECONDS);

                assertTrue(firstOk || editOk, "at least one reply must be written (round " + round + ")");
                ProviderReply after = stored(id).getProviderReply();
                assertNotNull(after.getCustomerNotifiedAt(), "the customer must be notified (round " + round + ")");
                assertNotifiedTimes(id, 1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F1 gap: a genuinely legacy public reply (stored before tracking) is treated as already announced")
    void legacyPublicReplyNotAnnouncedOnEdit() {
        Review review = published("b8");
        ProviderReply legacy = new ProviderReply(); // notificationTracked false, no customerNotifiedAt
        legacy.setText(CLEAN);
        legacy.setRepliedAt(Instant.now().minus(Duration.ofDays(1)));
        review.setProviderReply(legacy);
        String id = reviewRepository.save(review).getId();

        reply(id, CLEAN + " - edited");

        ProviderReply after = stored(id).getProviderReply();
        assertNotNull(after.getCustomerNotifiedAt());
        assertTrue(after.isNotificationTracked());
        assertNotifiedTimes(id, 0);
    }

    // ------------------------------------------------------------------ F2: hidden reply is never overwritten

    @Test
    @DisplayName("F2: the atomic reply update does not match a hidden reply: text and hidden state stay unchanged")
    void atomicUpdateNeverTouchesHiddenReply() {
        String id = published("b6").getId();
        reply(id, CLEAN);
        moderationService.hideReply(MODERATOR, id, RemovalReason.OFFENSIVE, null, rev(id));
        long revisionAfterHide = rev(id);

        ProviderReply attempt = new ProviderReply();
        attempt.setText("Trying to replace a hidden reply");
        attempt.setRepliedAt(Instant.now());
        // Same notification record as stored, so only the hidden-reply rule can stop this write
        attempt.setCustomerNotifiedAt(stored(id).getProviderReply().getCustomerNotifiedAt());
        assertTrue(reviewUpdates.applyProviderReply(id, PROVIDER, attempt, Instant.now()).isEmpty());
        assertCode(assertThrows(ApiException.class, () -> reply(id, "New text")), "REPLY_HIDDEN");

        Review after = stored(id);
        assertTrue(after.getProviderReply().isHidden());
        assertEquals(CLEAN, after.getProviderReply().getText());
        assertEquals(revisionAfterHide, after.getModerationRevision());
    }

    @Test
    @DisplayName("F2: moderator hide and provider edit at the same moment: exactly one wins; a hidden reply is never un-hidden or replaced")
    void concurrentHideAndEdit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < ROUNDS; i++) {
                final int round = i;
                String id = published("race-" + round).getId();
                reply(id, CLEAN);
                long seen = rev(id);
                CountDownLatch start = new CountDownLatch(1);

                Future<Boolean> hide = pool.submit(attempt(start,
                        () -> moderationService.hideReply(MODERATOR, id, RemovalReason.OFFENSIVE, null, seen)));
                Future<Boolean> edit = pool.submit(attempt(start, () -> reply(id, "Edited " + round)));
                start.countDown();
                boolean hidden = hide.get(30, TimeUnit.SECONDS);
                boolean edited = edit.get(30, TimeUnit.SECONDS);

                assertNotEquals(hidden, edited, "exactly one of hide / edit must win (round " + round + ")");
                ProviderReply after = stored(id).getProviderReply();
                assertEquals(hidden, after.isHidden());
                assertEquals(hidden ? CLEAN : "Edited " + round, after.getText());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Runs the action after the start signal; true when it succeeded, false on a 409 conflict. */
    private static Callable<Boolean> attempt(CountDownLatch start, Runnable action) {
        return () -> {
            start.await();
            try {
                action.run();
                return true;
            } catch (ApiException ex) {
                assertEquals(409, ex.getStatus().value(), "only conflicts are expected: " + ex.getErrorCode());
                return false;
            }
        };
    }
}
