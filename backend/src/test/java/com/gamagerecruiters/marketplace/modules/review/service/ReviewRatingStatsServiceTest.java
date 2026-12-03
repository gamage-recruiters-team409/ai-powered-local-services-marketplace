package com.gamagerecruiters.marketplace.modules.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewRatingStats;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

class ReviewRatingStatsServiceTest {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void mapsFacadeRatingFieldsForAPublishedProviderAggregate() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        when(mongoTemplate.findById(anyString(), org.mockito.ArgumentMatchers.eq(ReviewRatingStats.class)))
                .thenReturn(null);
        when(ratingQuery.countPublishedByRating("provider-1"))
                .thenReturn(Map.of(5, 2L, 3, 1L));
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        RatingAggregate aggregate = service.getProviderRating("provider-1");

        assertThat(aggregate.subjectId()).isEqualTo("provider-1");
        assertThat(aggregate.ratingAvg()).isEqualTo(4.3);
        assertThat(aggregate.ratingCount()).isEqualTo(3L);
    }

    @Test
    void reportsZeroAverageAndZeroCountForAProviderWithNoPublishedReviews() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        when(mongoTemplate.findById(anyString(), org.mockito.ArgumentMatchers.eq(ReviewRatingStats.class)))
                .thenReturn(null);
        when(ratingQuery.countPublishedByRating("provider-empty"))
                .thenReturn(Map.of());
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        RatingAggregate aggregate = service.getProviderRating("provider-empty");

        assertThat(aggregate.subjectId()).isEqualTo("provider-empty");
        assertThat(aggregate.ratingAvg()).isZero();
        assertThat(aggregate.ratingCount()).isZero();
    }

    @Test
    void marketplaceAverageWeighsEveryPublishedReviewOnce() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        when(ratingQuery.countAllPublishedByRating()).thenReturn(Map.of(5, 6L, 4, 3L, 2, 1L));
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        RatingAggregate aggregate = service.getMarketplaceAverageRating();

        assertThat(aggregate.subjectId()).isEqualTo(ReviewRatingStatsService.MARKETPLACE_SUBJECT_ID);
        assertThat(aggregate.ratingAvg()).isEqualTo(4.4); // (30 + 12 + 2) / 10
        assertThat(aggregate.ratingCount()).isEqualTo(10L);
    }

    @Test
    void marketplaceAverageIsZeroWithoutPublishedReviews() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        when(ratingQuery.countAllPublishedByRating()).thenReturn(Map.of());
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        RatingAggregate aggregate = service.getMarketplaceAverageRating();

        assertThat(aggregate.ratingAvg()).isZero();
        assertThat(aggregate.ratingCount()).isZero();
    }

    @Test
    void reportedReviewCountUsesTheModerationQueueRule() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        when(mongoTemplate.count(any(Query.class), eq(Review.class))).thenReturn(7L);
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        assertThat(service.countReportedReviews()).isEqualTo(7L);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);
        org.mockito.Mockito.verify(mongoTemplate).count(captor.capture(), eq(Review.class));
        String query = captor.getValue().getQueryObject().toJson();
        assertThat(query).contains("AWAITING_MODERATION").contains("PUBLISHED").contains("openReportCount");
    }

    @Test
    void perPeriodProviderRatingsUseTheRatingCountsOfThePeriod() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        ReviewRatingQuery ratingQuery = mock(ReviewRatingQuery.class);
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");
        Map<String, Map<Integer, Long>> counts = new java.util.LinkedHashMap<>();
        counts.put("provider-1", Map.of(5, 1L, 4, 1L));
        counts.put("provider-2", Map.of());
        when(ratingQuery.countPublishedByRatingBetween(List.of("provider-1", "provider-2"), from, to)).thenReturn(counts);
        ReviewRatingStatsService service = new ReviewRatingStatsService(mongoTemplate, ratingQuery, CLOCK);

        Map<String, RatingAggregate> ratings = service.getProviderRatingsBetween(List.of("provider-1", "provider-2"), from, to);

        assertThat(ratings.get("provider-1")).isEqualTo(new RatingAggregate("provider-1", 4.5, 2));
        assertThat(ratings.get("provider-2")).isEqualTo(new RatingAggregate("provider-2", 0.0, 0));
    }

    @Test
    void perPeriodQueriesRejectAnEmptyOrReversedPeriod() {
        ReviewRatingStatsService service = new ReviewRatingStatsService(
                mock(MongoTemplate.class), mock(ReviewRatingQuery.class), CLOCK);
        Instant at = Instant.parse("2026-11-01T00:00:00Z");

        assertThatThrownBy(() -> service.getProviderRatingsBetween(List.of("p"), at, at))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.countReviewFlagsBetween(at.plusSeconds(1), at))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.countReviewFlagsBetween(null, at))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
