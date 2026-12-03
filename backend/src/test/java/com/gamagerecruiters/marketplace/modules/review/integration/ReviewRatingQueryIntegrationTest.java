package com.gamagerecruiters.marketplace.modules.review.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.Map;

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
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationAction;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportStatus;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewReport;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewFlagCounts;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingQuery;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewService;

/** Real MongoDB check of the rating aggregation: only PUBLISHED reviews of the provider count. */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "true")
class ReviewRatingQueryIntegrationTest {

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
    private ReviewRatingQuery ratingQuery;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private ReviewRatingFacade ratingFacade;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void clean() {
        reviewRepository.deleteAll();
        mongoTemplate.remove(new Query(), ReviewReport.class);
    }

    private void save(String bookingId, String providerId, int rating, ReviewStatus status) {
        save(bookingId, providerId, rating, status, 0);
    }

    private void save(String bookingId, String providerId, int rating, ReviewStatus status, int openReports) {
        Review review = new Review();
        review.setOpenReportCount(openReports);
        review.setBookingId(bookingId);
        review.setListingId("listing-1");
        review.setProviderId(providerId);
        review.setCustomerId("cust-" + bookingId);
        review.setRating(rating);
        review.setStatus(status);
        review.setCreatedAt(Instant.now());
        review.setUpdatedAt(Instant.now());
        reviewRepository.save(review);
    }

    @Test
    @DisplayName("Counts only PUBLISHED reviews of the provider, grouped by rating")
    void countsPublishedByRating() {
        save("b1", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b2", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b3", "prov-1", 4, ReviewStatus.PUBLISHED);
        save("b4", "prov-1", 1, ReviewStatus.REMOVED);
        save("b5", "prov-1", 2, ReviewStatus.AWAITING_MODERATION);
        save("b6", "prov-2", 1, ReviewStatus.PUBLISHED);

        Map<Integer, Long> counts = ratingQuery.countPublishedByRating("prov-1");

        assertEquals(Map.of(5, 2L, 4, 1L), counts);

        RatingSummaryResponse summary = reviewService.getRatingSummary("prov-1");
        assertEquals(3, summary.reviewCount());
        assertEquals(4.7, summary.averageRating()); // 14 / 3 = 4.67
    }

    @Test
    @DisplayName("Admin Console: marketplace average counts every PUBLISHED review once, across providers")
    void marketplaceAverageAcrossAllPublishedReviews() {
        save("b1", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b2", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b3", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b4", "prov-2", 3, ReviewStatus.PUBLISHED);
        save("b5", "prov-2", 1, ReviewStatus.REMOVED);
        save("b6", "prov-3", 1, ReviewStatus.AWAITING_MODERATION);

        RatingAggregate marketplace = ratingFacade.getMarketplaceAverageRating();

        assertEquals("MARKETPLACE", marketplace.subjectId());
        assertEquals(4, marketplace.ratingCount());
        assertEquals(4.5, marketplace.ratingAvg()); // 18 / 4 (review-weighted, not the average of provider averages)
    }

    @Test
    @DisplayName("Admin Console: reported content = held reviews + published reviews with open reports")
    void countsReviewsWaitingForModeration() {
        save("b1", "prov-1", 5, ReviewStatus.PUBLISHED);
        save("b2", "prov-1", 4, ReviewStatus.PUBLISHED, 2);
        save("b3", "prov-2", 2, ReviewStatus.AWAITING_MODERATION);
        save("b4", "prov-2", 1, ReviewStatus.REMOVED, 1);

        assertEquals(2, ratingFacade.countReportedReviews());
    }

    // ------------------------------------------------------------------ per-period analytics (WP10)

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private Review saveAt(String bookingId, String providerId, int rating, ReviewStatus status, Instant createdAt) {
        Review review = new Review();
        review.setBookingId(bookingId);
        review.setListingId("listing-1");
        review.setProviderId(providerId);
        review.setCustomerId("cust-" + bookingId);
        review.setRating(rating);
        review.setStatus(status);
        review.setCreatedAt(createdAt);
        review.setUpdatedAt(createdAt);
        return reviewRepository.save(review);
    }

    private static ModerationEntry entry(ModerationAction action, Instant at, ModerationFlag... flags) {
        ModerationEntry entry = ModerationEntry.of(action, null, null, ModerationEntry.SYSTEM, at);
        entry.setFlags(List.of(flags));
        return entry;
    }

    private void report(String reviewId, ReportReason reason, Instant at) {
        ReviewReport report = new ReviewReport();
        report.setReviewId(reviewId);
        report.setReporterId("reporter-" + reason + "-" + at.toEpochMilli());
        report.setReason(reason);
        report.setStatus(ReportStatus.OPEN);
        report.setCreatedAt(at);
        mongoTemplate.insert(report);
    }

    @Test
    @DisplayName("WP10: per-period provider ratings – only PUBLISHED reviews created in [from, to); unknown provider 0.0 / 0")
    void providerRatingsBetween() {
        saveAt("b1", "prov-1", 5, ReviewStatus.PUBLISHED, FROM);                        // start included
        saveAt("b2", "prov-1", 4, ReviewStatus.PUBLISHED, Instant.parse("2026-11-15T10:00:00Z"));
        saveAt("b3", "prov-1", 1, ReviewStatus.PUBLISHED, TO);                          // end excluded
        saveAt("b4", "prov-1", 1, ReviewStatus.PUBLISHED, Instant.parse("2026-10-31T23:59:59Z"));
        saveAt("b5", "prov-1", 1, ReviewStatus.REMOVED, Instant.parse("2026-11-10T00:00:00Z"));
        saveAt("b6", "prov-2", 3, ReviewStatus.PUBLISHED, Instant.parse("2026-11-20T00:00:00Z"));
        saveAt("b7", "prov-3", 5, ReviewStatus.PUBLISHED, Instant.parse("2026-11-20T00:00:00Z")); // not requested

        Map<String, RatingAggregate> ratings = ratingFacade.getProviderRatingsBetween(
                List.of("prov-1", "prov-2", "prov-none", " "), FROM, TO);

        assertEquals(List.of("prov-1", "prov-2", "prov-none"), List.copyOf(ratings.keySet()));
        assertEquals(new RatingAggregate("prov-1", 4.5, 2), ratings.get("prov-1"));
        assertEquals(new RatingAggregate("prov-2", 3.0, 1), ratings.get("prov-2"));
        assertEquals(new RatingAggregate("prov-none", 0.0, 0), ratings.get("prov-none"));
    }

    @Test
    @DisplayName("WP10: per-period review flags – reports by reason, automated holds by flag, removed reviews")
    void reviewFlagsBetween() {
        Instant inside = Instant.parse("2026-11-10T00:00:00Z");
        Instant before = Instant.parse("2026-10-20T00:00:00Z");

        Review heldTwice = saveAt("b1", "prov-1", 1, ReviewStatus.REMOVED, inside);
        heldTwice.setModerationHistory(List.of(
                entry(ModerationAction.AUTO_FLAGGED, inside, ModerationFlag.CONTACT_DETAILS, ModerationFlag.LINK),
                entry(ModerationAction.REMOVED, inside.plusSeconds(3600))));
        reviewRepository.save(heldTwice);
        Review oldHold = saveAt("b2", "prov-1", 2, ReviewStatus.PUBLISHED, before);
        oldHold.setModerationHistory(List.of(
                entry(ModerationAction.AUTO_FLAGGED, before, ModerationFlag.BLOCKED_WORDS),  // outside the period
                entry(ModerationAction.PUBLISHED, before.plusSeconds(60))));
        reviewRepository.save(oldHold);
        Review removedLate = saveAt("b3", "prov-2", 1, ReviewStatus.REMOVED, inside);
        removedLate.setModerationHistory(List.of(entry(ModerationAction.REMOVED, TO)));  // end excluded
        reviewRepository.save(removedLate);

        report(heldTwice.getId(), ReportReason.SPAM, inside);
        report(heldTwice.getId(), ReportReason.SPAM, inside.plusSeconds(1));
        report(oldHold.getId(), ReportReason.FAKE, inside);
        report(oldHold.getId(), ReportReason.OFFENSIVE, before);                        // outside the period

        ReviewFlagCounts counts = ratingFacade.countReviewFlagsBetween(FROM, TO);

        assertEquals(2L, counts.reportsByReason().get(ReportReason.SPAM));
        assertEquals(1L, counts.reportsByReason().get(ReportReason.FAKE));
        assertEquals(0L, counts.reportsByReason().get(ReportReason.OFFENSIVE));
        assertEquals(ReportReason.values().length, counts.reportsByReason().size());
        assertEquals(1L, counts.automatedHoldsByFlag().get(ModerationFlag.CONTACT_DETAILS));
        assertEquals(1L, counts.automatedHoldsByFlag().get(ModerationFlag.LINK));
        assertEquals(0L, counts.automatedHoldsByFlag().get(ModerationFlag.BLOCKED_WORDS));
        assertEquals(ModerationFlag.values().length, counts.automatedHoldsByFlag().size());
        assertEquals(1L, counts.removedReviews());
    }
}
