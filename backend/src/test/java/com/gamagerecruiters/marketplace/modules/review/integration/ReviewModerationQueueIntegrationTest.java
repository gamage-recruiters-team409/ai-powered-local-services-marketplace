package com.gamagerecruiters.marketplace.modules.review.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationAction;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.PublishReason;
import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportStatus;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewRatingStats;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewReport;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationQueueCounts;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ProviderReplyRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.PublishReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RemoveReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.ReportReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RestoreReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.UndoDecisionRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationQueueQuery;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationQueueTab;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationSource;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewPeople;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewService;

/**
 * Real MongoDB (replica set, transactions): the S14 tabs and filters with their counts, the required publish
 * reason, and undoing a decision (status, removal reason, re-opened reports, ratings, revision and time rules).
 * Names come from a mocked {@link ReviewPeople}, so the name search can be checked without user accounts.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "true")
class ReviewModerationQueueIntegrationTest {

    private static final String PROVIDER = "prov-1";
    private static final String LISTING = "listing-1";
    private static final String MODERATOR = "mod-1";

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
    private MongoTemplate mongoTemplate;

    @Autowired
    private ReviewModerationService moderationService;

    @Autowired
    private ReviewRatingFacade ratingFacade;

    @MockitoBean
    private ReviewPeople people;

    @Autowired
    private ReviewService reviewService;

    @BeforeEach
    void clean() {
        reviewRepository.deleteAll();
        mongoTemplate.remove(new Query(), ReviewReport.class);
        mongoTemplate.remove(new Query(), ReviewRatingStats.class);
    }

    private Review save(String bookingId, String providerId, int rating, ReviewStatus status, String comment,
                        Instant createdAt, ModerationFlag... flags) {
        Review review = new Review();
        review.setBookingId(bookingId);
        review.setListingId(LISTING);
        review.setProviderId(providerId);
        review.setCustomerId("cust-" + bookingId);
        review.setRating(rating);
        review.setComment(comment);
        review.setStatus(status);
        review.setModerationFlags(new ArrayList<>(List.of(flags)));
        review.setCreatedAt(createdAt);
        review.setUpdatedAt(createdAt);
        return reviewRepository.save(review);
    }

    private Review held(String bookingId, ModerationFlag... flags) {
        return save(bookingId, PROVIDER, 2, ReviewStatus.AWAITING_MODERATION, "Comment " + bookingId,
                Instant.now().minus(Duration.ofHours(1)), flags);
    }

    private Review published(String bookingId) {
        return save(bookingId, PROVIDER, 4, ReviewStatus.PUBLISHED, "Comment " + bookingId,
                Instant.now().minus(Duration.ofHours(2)));
    }

    private Review stored(String reviewId) {
        return reviewRepository.findById(reviewId).orElseThrow();
    }

    private long rev(String reviewId) {
        return stored(reviewId).getModerationRevision();
    }

    private List<ReviewReport> reports(String reviewId) {
        return mongoTemplate.find(new Query(Criteria.where("reviewId").is(reviewId)), ReviewReport.class);
    }

    private static ModerationQueueQuery tab(ModerationQueueTab tab) {
        return new ModerationQueueQuery(tab, null, null, null, null, null, 0, 20);
    }

    private static List<String> ids(ModerationPageResponse page) {
        return page.content().stream().map(ModerationReviewResponse::id).toList();
    }

    private static void assertCode(Exception ex, String code) {
        assertEquals(code, assertInstanceOf(ApiException.class, ex).getErrorCode());
    }

    // ------------------------------------------------------------------ S14 tabs, filters, counts

    @Test
    @DisplayName("Tabs: Pending = held + reported; Removed; Resolved = published after a decision; counts match")
    void tabsAndCounts() {
        Review heldRule = held("b1", ModerationFlag.CONTACT_DETAILS);
        Review reported = published("b2");
        moderationService.reportReview("cust-x", Role.CUSTOMER, reported.getId(), new ReportReviewRequest(ReportReason.SPAM, null));
        Review toRemove = held("b3", ModerationFlag.LINK);
        Review toPublish = held("b4", ModerationFlag.AI_SCORE);
        published("b5"); // never moderated: in no tab

        moderationService.remove(MODERATOR, toRemove.getId(),
                new RemoveReviewRequest(RemovalReason.SPAM, null, rev(toRemove.getId())));
        moderationService.publish(MODERATOR, toPublish.getId(),
                new PublishReviewRequest(PublishReason.AUTOMATIC_CHECK_WRONG, null, rev(toPublish.getId())));

        assertEquals(List.of(reported.getId(), heldRule.getId()), ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING))));
        assertEquals(List.of(toRemove.getId()), ids(moderationService.getQueue(tab(ModerationQueueTab.REMOVED))));
        assertEquals(List.of(toPublish.getId()), ids(moderationService.getQueue(tab(ModerationQueueTab.RESOLVED))));
        assertEquals(new ModerationQueueCounts(2, 1, 1), moderationService.getQueueCounts(tab(ModerationQueueTab.PENDING)));
        // The earlier "Reported Content" card count is unchanged (same rule as the Pending tab)
        assertEquals(2, ratingFacade.countReportedReviews());
    }

    @Test
    @DisplayName("Filters: source, star rating, submitted period and search (text or name) – also applied to the counts")
    void filters() {
        Instant now = Instant.now();
        Review rule = save("b1", PROVIDER, 2, ReviewStatus.AWAITING_MODERATION, "Call me on 0771234567",
                now.minus(Duration.ofDays(2)), ModerationFlag.CONTACT_DETAILS, ModerationFlag.AI_SCORE);
        Review ai = save("b2", "prov-2", 1, ReviewStatus.AWAITING_MODERATION, "Total scam, send money first",
                now.minus(Duration.ofDays(20)), ModerationFlag.AI_SCORE);
        Review report = save("b3", "prov-3", 1, ReviewStatus.PUBLISHED, "Rude staff", now.minus(Duration.ofDays(1)));
        moderationService.reportReview("cust-x", Role.CUSTOMER, report.getId(), new ReportReviewRequest(ReportReason.OFFENSIVE, null));

        ModerationQueueQuery base = tab(ModerationQueueTab.PENDING);
        assertEquals(List.of(rule.getId()), ids(moderationService.getQueue(with(base, ModerationSource.RULE_CHECK, null, null, null))));
        assertEquals(List.of(ai.getId()), ids(moderationService.getQueue(with(base, ModerationSource.AI_SCORE, null, null, null))));
        assertEquals(List.of(report.getId()), ids(moderationService.getQueue(with(base, ModerationSource.USER_REPORT, null, null, null))));
        assertEquals(List.of(ai.getId(), report.getId()), ids(moderationService.getQueue(with(base, null, 1, null, null))));
        assertEquals(List.of(rule.getId(), report.getId()),
                ids(moderationService.getQueue(with(base, null, null, now.minus(Duration.ofDays(7)), null))));
        assertEquals(List.of(ai.getId()), ids(moderationService.getQueue(with(base, null, null, null, "SCAM"))));

        // Name search: the provider of b3 is called "Shine Cleaners"
        when(people.idsWithNameContaining(anyCollection(), eq("shine"))).thenReturn(Set.of("prov-3"));
        assertEquals(List.of(report.getId()), ids(moderationService.getQueue(with(base, null, null, null, "shine"))));

        assertEquals(new ModerationQueueCounts(1, 0, 0),
                moderationService.getQueueCounts(with(base, ModerationSource.AI_SCORE, null, null, null)));
    }

    private static ModerationQueueQuery with(ModerationQueueQuery base, ModerationSource source, Integer rating,
                                             Instant from, String search) {
        return new ModerationQueueQuery(base.tab(), source, rating, from, null, search, 0, 20);
    }

    // ------------------------------------------------------------------ S16 publish reason

    @Test
    @DisplayName("Publish needs a reason (400) and the reason is saved in the history")
    void publishReasonRequired() {
        Review review = held("b1", ModerationFlag.LINK);

        assertCode(assertThrows(ApiException.class, () -> moderationService.publish(MODERATOR, review.getId(),
                new PublishReviewRequest(null, null, rev(review.getId())))), "VALIDATION_FAILED");
        assertEquals(ReviewStatus.AWAITING_MODERATION, stored(review.getId()).getStatus());

        moderationService.publish(MODERATOR, review.getId(),
                new PublishReviewRequest(PublishReason.NO_POLICY_VIOLATION, "Shop website is fine", rev(review.getId())));
        ModerationEntry entry = stored(review.getId()).getModerationHistory().get(0);
        assertEquals(ModerationAction.PUBLISHED, entry.getAction());
        assertEquals(PublishReason.NO_POLICY_VIOLATION, entry.getPublishReason());
        assertEquals("Shop website is fine", entry.getNote());
    }

    // ------------------------------------------------------------------ Undo

    @Test
    @DisplayName("Undo a removal of a reported review: published again, reports re-opened, reason cleared, rating restored")
    void undoRemoval() {
        Review review = published("b1");
        moderationService.reportReview("cust-x", Role.CUSTOMER, review.getId(), new ReportReviewRequest(ReportReason.SPAM, null));
        moderationService.reportReview("cust-y", Role.CUSTOMER, review.getId(), new ReportReviewRequest(ReportReason.FAKE, null));
        ModerationReviewResponse removed = moderationService.remove(MODERATOR, review.getId(),
                new RemoveReviewRequest(RemovalReason.SPAM, null, rev(review.getId())));
        assertEquals(0, ratingFacade.getProviderRating(PROVIDER).ratingCount());

        ModerationReviewResponse undone = moderationService.undo(MODERATOR, review.getId(),
                new UndoDecisionRequest(removed.moderationRevision()));

        assertEquals(ReviewStatus.PUBLISHED, undone.status());
        assertEquals(2, undone.openReportCount());
        assertNull(undone.removalReason());
        Review stored = stored(review.getId());
        assertNull(stored.getRemovalReason());
        assertEquals(ModerationAction.UNDONE, stored.getModerationHistory().get(stored.getModerationHistory().size() - 1).getAction());
        assertEquals(ModerationAction.REMOVED,
                stored.getModerationHistory().get(stored.getModerationHistory().size() - 1).getUndoneAction());
        reports(review.getId()).forEach(report -> {
            assertEquals(ReportStatus.OPEN, report.getStatus());
            assertNull(report.getResolution());
        });
        assertEquals(1, ratingFacade.getProviderRating(PROVIDER).ratingCount());
        assertEquals(List.of(review.getId()), ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING))));
    }

    @Test
    @DisplayName("Undo a publish: held again; undo a restore: removed again with the earlier reason")
    void undoPublishAndRestore() {
        Review heldReview = held("b1", ModerationFlag.CONTACT_DETAILS);
        ModerationReviewResponse publishedReview = moderationService.publish(MODERATOR, heldReview.getId(),
                new PublishReviewRequest(PublishReason.NO_POLICY_VIOLATION, null, rev(heldReview.getId())));
        assertEquals(ReviewStatus.AWAITING_MODERATION, moderationService.undo(MODERATOR, heldReview.getId(),
                new UndoDecisionRequest(publishedReview.moderationRevision())).status());

        Review other = published("b2");
        moderationService.remove(MODERATOR, other.getId(), new RemoveReviewRequest(RemovalReason.OFFENSIVE, null, rev(other.getId())));
        ModerationReviewResponse restored = moderationService.restore(MODERATOR, other.getId(),
                new RestoreReviewRequest(null, rev(other.getId())));
        ModerationReviewResponse removedAgain = moderationService.undo(MODERATOR, other.getId(),
                new UndoDecisionRequest(restored.moderationRevision()));
        assertEquals(ReviewStatus.REMOVED, removedAgain.status());
        assertEquals(RemovalReason.OFFENSIVE.getLabel(), removedAgain.removalReason());
        assertEquals(RemovalReason.OFFENSIVE, stored(other.getId()).getRemovalReason());
    }

    @Test
    @DisplayName("Undo is refused: another moderator, a later change (409 conflict), nothing to undo, or too late")
    void undoRules() {
        Review review = held("b1", ModerationFlag.LINK);
        assertCode(assertThrows(ApiException.class, () -> moderationService.undo(MODERATOR, review.getId(),
                new UndoDecisionRequest(rev(review.getId())))), "REVIEW_UNDO_NOT_AVAILABLE");

        ModerationReviewResponse removed = moderationService.remove(MODERATOR, review.getId(),
                new RemoveReviewRequest(RemovalReason.SPAM, null, rev(review.getId())));
        assertCode(assertThrows(ApiException.class, () -> moderationService.undo("mod-2", review.getId(),
                new UndoDecisionRequest(removed.moderationRevision()))), "REVIEW_UNDO_NOT_AVAILABLE");
        assertCode(assertThrows(ApiException.class, () -> moderationService.undo(MODERATOR, review.getId(),
                new UndoDecisionRequest(removed.moderationRevision() - 1))), "REVIEW_UPDATE_CONFLICT");

        // A decision older than the undo window
        Review old = save("b2", PROVIDER, 3, ReviewStatus.REMOVED, "Old", Instant.now().minus(Duration.ofDays(1)));
        ModerationEntry entry = ModerationEntry.of(ModerationAction.REMOVED, ReviewStatus.PUBLISHED, ReviewStatus.REMOVED,
                MODERATOR, Instant.now().minus(ReviewModerationService.UNDO_WINDOW).minusSeconds(60));
        entry.setReasonCode(RemovalReason.SPAM);
        old.setModerationHistory(new ArrayList<>(List.of(entry)));
        old.setRemovalReason(RemovalReason.SPAM);
        reviewRepository.save(old);
        assertCode(assertThrows(ApiException.class, () -> moderationService.undo(MODERATOR, old.getId(),
                new UndoDecisionRequest(rev(old.getId())))), "REVIEW_UNDO_NOT_AVAILABLE");
        assertEquals(ReviewStatus.REMOVED, stored(old.getId()).getStatus());
    }

    // ------------------------------------------------------------------ held provider replies

    @Test
    @DisplayName("Provider reply with contact details is held: hidden from customers, in Pending as REPLY_CHECK; approve shows it")
    void heldReplyApproved() {
        Review review = published("b1");

        reviewService.replyToReview(PROVIDER, review.getId(), new ProviderReplyRequest("Call me on 0771234567"));

        Review stored = stored(review.getId());
        assertTrue(stored.getProviderReply().isAwaitingModeration());
        assertTrue(stored.getProviderReply().getFlags().contains(ModerationFlag.CONTACT_DETAILS));
        assertNull(reviewService.getPublishedReviews(PROVIDER, 0, 10).content().get(0).providerReply());
        assertTrue(reviewService.getProviderOwnReviews(PROVIDER, 0, 10).content().get(0).providerReply().awaitingModeration());
        ModerationPageResponse pending = moderationService.getQueue(tab(ModerationQueueTab.PENDING));
        assertEquals(List.of(review.getId()), ids(pending));
        assertEquals("REPLY_CHECK", pending.content().get(0).source());
        assertEquals(List.of(review.getId()), ids(moderationService.getQueue(
                with(tab(ModerationQueueTab.PENDING), ModerationSource.REPLY_CHECK, null, null, null))));

        ModerationReviewResponse approved = moderationService.approveReply(MODERATOR, review.getId(), "Office number",
                rev(review.getId()));

        assertFalse(approved.providerReply().awaitingModeration());
        assertEquals("Call me on 0771234567",
                reviewService.getPublishedReviews(PROVIDER, 0, 10).content().get(0).providerReply().text());
        Review after = stored(review.getId());
        assertEquals(ModerationAction.REPLY_APPROVED,
                after.getModerationHistory().get(after.getModerationHistory().size() - 1).getAction());
        assertEquals(List.of(), ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING))));
        // Approving again is refused
        assertCode(assertThrows(ApiException.class, () -> moderationService.approveReply(MODERATOR, review.getId(),
                null, rev(review.getId()))), "REPLY_NOT_AWAITING_MODERATION");
    }

    @Test
    @DisplayName("A held reply can be hidden instead; a clean reply is shown at once")
    void heldReplyHiddenAndCleanReplyShown() {
        Review held = published("b1");
        reviewService.replyToReview(PROVIDER, held.getId(), new ProviderReplyRequest("Visit www.cheapfix.lk"));
        moderationService.hideReplyFromQueue(MODERATOR, held.getId(), RemovalReason.CONTACT_DETAILS, null, rev(held.getId()));

        Review hidden = stored(held.getId());
        assertTrue(hidden.getProviderReply().isHidden());
        assertFalse(hidden.getProviderReply().isAwaitingModeration());
        assertEquals(List.of(), ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING))));

        Review clean = published("b2");
        reviewService.replyToReview(PROVIDER, clean.getId(), new ProviderReplyRequest("Thank you for the kind words"));
        assertFalse(stored(clean.getId()).getProviderReply().isAwaitingModeration());
    }

    // ------------------------------------------------------------------ TL F3: one lifecycle for reviews and replies

    private ModerationQueueCounts counts() {
        return moderationService.getQueueCounts(tab(ModerationQueueTab.PENDING));
    }

    /** Every tab lists exactly what its count says, and no review is in two tabs. */
    private void assertTabs(List<String> pending, List<String> removed, List<String> resolved) {
        assertEquals(pending, ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING))));
        assertEquals(removed, ids(moderationService.getQueue(tab(ModerationQueueTab.REMOVED))));
        assertEquals(resolved, ids(moderationService.getQueue(tab(ModerationQueueTab.RESOLVED))));
        assertEquals(new ModerationQueueCounts(pending.size(), removed.size(), resolved.size()), counts());
    }

    private String withHeldReply(String bookingId) {
        Review review = published(bookingId);
        reviewService.replyToReview(PROVIDER, review.getId(), new ProviderReplyRequest("Call me on 0771234567"));
        assertTrue(stored(review.getId()).getProviderReply().isAwaitingModeration());
        return review.getId();
    }

    @Test
    @DisplayName("TL F3: reply-only moderation, then approval -> Pending to Resolved, counts follow")
    void replyOnlyApproved() {
        String id = withHeldReply("b1");
        assertTabs(List.of(id), List.of(), List.of());

        moderationService.approveReply(MODERATOR, id, null, rev(id));

        assertTabs(List.of(), List.of(), List.of(id));
    }

    @Test
    @DisplayName("TL F3: reply-only moderation, then hiding the reply -> Pending to Resolved, counts follow")
    void replyOnlyHidden() {
        String id = withHeldReply("b1");

        moderationService.hideReplyFromQueue(MODERATOR, id, RemovalReason.CONTACT_DETAILS, null, rev(id));

        assertTabs(List.of(), List.of(), List.of(id));
    }

    @Test
    @DisplayName("TL F3: removing a review whose reply is waiting -> only in Removed (not Pending); restore -> Pending again")
    void removedWhileReplyWaiting() {
        String id = withHeldReply("b1");

        moderationService.remove(MODERATOR, id, new RemoveReviewRequest(RemovalReason.OFFENSIVE, null, rev(id)));

        assertTabs(List.of(), List.of(id), List.of());
        // The reply source no longer applies to a removed review, in the filter and in the response
        assertEquals(List.of(), ids(moderationService.getQueue(
                with(tab(ModerationQueueTab.REMOVED), ModerationSource.REPLY_CHECK, null, null, null))));
        assertEquals(List.of(id), ids(moderationService.getQueue(
                with(tab(ModerationQueueTab.REMOVED), ModerationSource.USER_REPORT, null, null, null))));
        assertEquals("USER_REPORT", moderationService.getQueue(tab(ModerationQueueTab.REMOVED)).content().get(0).source());
        assertEquals(new ModerationQueueCounts(0, 0, 0), moderationService.getQueueCounts(
                with(tab(ModerationQueueTab.PENDING), ModerationSource.REPLY_CHECK, null, null, null)));

        // Restored: the reply is still not approved, so it waits for a moderator again
        moderationService.restore(MODERATOR, id, new RestoreReviewRequest(null, rev(id)));
        assertTabs(List.of(id), List.of(), List.of());
        assertEquals("REPLY_CHECK", moderationService.getQueue(tab(ModerationQueueTab.PENDING)).content().get(0).source());
    }

    @Test
    @DisplayName("TL F3: open reports and a waiting reply -> Pending once; approve reply -> still Pending; dismiss -> Resolved")
    void reportsAndWaitingReply() {
        String id = withHeldReply("b1");
        moderationService.reportReview("cust-x", Role.CUSTOMER, id, new ReportReviewRequest(ReportReason.SPAM, null));

        assertTabs(List.of(id), List.of(), List.of());
        assertEquals(List.of(id), ids(moderationService.getQueue(
                with(tab(ModerationQueueTab.PENDING), ModerationSource.REPLY_CHECK, null, null, null))));
        assertEquals(List.of(), ids(moderationService.getQueue(
                with(tab(ModerationQueueTab.PENDING), ModerationSource.USER_REPORT, null, null, null))));

        moderationService.approveReply(MODERATOR, id, null, rev(id));
        // The open report still waits for a decision
        assertTabs(List.of(id), List.of(), List.of());
        assertEquals("USER_REPORT", moderationService.getQueue(tab(ModerationQueueTab.PENDING)).content().get(0).source());

        moderationService.publish(MODERATOR, id, new PublishReviewRequest(PublishReason.NO_POLICY_VIOLATION, null, rev(id)));
        assertTabs(List.of(), List.of(), List.of(id));
    }

    @Test
    @DisplayName("TL F3: a mixed queue keeps every review in exactly one tab with matching counts")
    void mixedQueueIsMutuallyExclusive() {
        Review heldReview = held("b1", ModerationFlag.LINK);
        String waitingReply = withHeldReply("b2");
        String removedWithReply = withHeldReply("b3");
        moderationService.remove(MODERATOR, removedWithReply,
                new RemoveReviewRequest(RemovalReason.SPAM, null, rev(removedWithReply)));
        String approvedReply = withHeldReply("b4");
        moderationService.approveReply(MODERATOR, approvedReply, null, rev(approvedReply));
        published("b5"); // never moderated: in no tab

        List<String> pending = ids(moderationService.getQueue(tab(ModerationQueueTab.PENDING)));
        List<String> removed = ids(moderationService.getQueue(tab(ModerationQueueTab.REMOVED)));
        List<String> resolved = ids(moderationService.getQueue(tab(ModerationQueueTab.RESOLVED)));
        assertEquals(Set.of(heldReview.getId(), waitingReply), Set.copyOf(pending));
        assertEquals(List.of(removedWithReply), removed);
        assertEquals(List.of(approvedReply), resolved);
        assertEquals(new ModerationQueueCounts(2, 1, 1), counts());
    }
}
