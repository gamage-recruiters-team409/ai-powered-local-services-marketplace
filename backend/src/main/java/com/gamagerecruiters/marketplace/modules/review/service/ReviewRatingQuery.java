package com.gamagerecruiters.marketplace.modules.review.service;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationAction;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewReport;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewFlagCounts;

/**
 * Counts PUBLISHED reviews per star value with one MongoDB aggregation, instead of loading every review.
 * Provider counts use the providerId+status+createdAt index; listing counts the listingId+status index;
 * the marketplace-wide count uses the status+createdAt index.
 */
@Component
public class ReviewRatingQuery {

    private final MongoTemplate mongoTemplate;

    public ReviewRatingQuery(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public Map<String, RatingSummaryResponse> getRatingSummaries(Collection<String> providerIds) {
        Map<String, RatingSummaryResponse> summaries = new LinkedHashMap<>();
        if (providerIds == null || providerIds.isEmpty()) {
            return summaries;
        }

        Set<String> ids = new LinkedHashSet<>();
        for (String providerId : providerIds) {
            if (providerId != null && !providerId.isBlank()) {
                ids.add(providerId);
            }
        }
        if (ids.isEmpty()) {
            return summaries;
        }
        Map<String, Map<Integer, Long>> countsByProvider = new LinkedHashMap<>();
        for (String providerId : ids) {
            countsByProvider.put(providerId, new HashMap<>());
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("providerId").in(ids)
                        .and("status").is(ReviewStatus.PUBLISHED.name())),
                Aggregation.group("providerId", "rating").count().as("count"));

        for (Document row : mongoTemplate.aggregate(aggregation, Review.class, Document.class).getMappedResults()) {
            Document groupKey = row.get("_id") instanceof Document doc ? doc : null;
            if (groupKey == null || !(groupKey.get("providerId") instanceof String providerId)) {
                continue;
            }
            Map<Integer, Long> counts = countsByProvider.get(providerId);
            Object rating = groupKey.get("rating");
            Object count = row.get("count");
            if (counts != null && rating instanceof Number r && count instanceof Number c) {
                counts.merge(r.intValue(), c.longValue(), Long::sum);
            }
        }

        countsByProvider.forEach((providerId, counts) ->
                summaries.put(providerId, ReviewServiceImpl.summarize(providerId, counts)));
        return summaries;
    }

    /** Star value (1–5) -> number of the provider's published reviews with that rating. */
    public Map<Integer, Long> countPublishedByRating(String providerId) {
        return countPublished("providerId", providerId);
    }

    /** Star value (1–5) -> number of the listing's published reviews with that rating (FR-REV-004). */
    public Map<Integer, Long> countPublishedByRatingForListing(String listingId) {
        return countPublished("listingId", listingId);
    }

    /** Star value (1–5) -> number of all published reviews in the marketplace (Admin Console average). */
    public Map<Integer, Long> countAllPublishedByRating() {
        return countByRating(Criteria.where("status").is(ReviewStatus.PUBLISHED.name()));
    }

    private Map<Integer, Long> countPublished(String field, String value) {
        return countByRating(Criteria.where(field).is(value).and("status").is(ReviewStatus.PUBLISHED.name()));
    }

    private Map<Integer, Long> countByRating(Criteria match) {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(match),
                Aggregation.group("rating").count().as("count"));

        Map<Integer, Long> counts = new HashMap<>();
        for (Document row : mongoTemplate.aggregate(aggregation, Review.class, Document.class).getMappedResults()) {
            Object rating = row.get("_id");
            Object count = row.get("count");
            if (rating instanceof Number r && count instanceof Number c) {
                counts.merge(r.intValue(), c.longValue(), Long::sum);
            }
        }
        return counts;
    }

    // ------------------------------------------------------------------ per-period analytics (WP10)

    /** Provider ID -> (star value -> count) of PUBLISHED reviews created in [from, to); every requested ID present. */
    public Map<String, Map<Integer, Long>> countPublishedByRatingBetween(Collection<String> providerIds,
            Instant from, Instant to) {
        Map<String, Map<Integer, Long>> countsByProvider = new LinkedHashMap<>();
        if (providerIds != null) {
            for (String providerId : providerIds) {
                if (providerId != null && !providerId.isBlank()) {
                    countsByProvider.putIfAbsent(providerId, new HashMap<>());
                }
            }
        }
        if (countsByProvider.isEmpty()) {
            return countsByProvider;
        }
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("providerId").in(countsByProvider.keySet())
                        .and("status").is(ReviewStatus.PUBLISHED.name())
                        .and("createdAt").gte(from).lt(to)),
                Aggregation.group("providerId", "rating").count().as("count"));
        for (Document row : mongoTemplate.aggregate(aggregation, Review.class, Document.class).getMappedResults()) {
            Document groupKey = row.get("_id") instanceof Document doc ? doc : null;
            if (groupKey == null || !(groupKey.get("providerId") instanceof String providerId)) {
                continue;
            }
            Map<Integer, Long> counts = countsByProvider.get(providerId);
            if (counts != null && groupKey.get("rating") instanceof Number r && row.get("count") instanceof Number c) {
                counts.merge(r.intValue(), c.longValue(), Long::sum);
            }
        }
        return countsByProvider;
    }

    /** Reports, automated holds and moderator removals in [from, to). */
    public ReviewFlagCounts countFlagsBetween(Instant from, Instant to) {
        Map<ReportReason, Long> reports = new EnumMap<>(ReportReason.class);
        for (ReportReason reason : ReportReason.values()) {
            reports.put(reason, 0L);
        }
        Aggregation byReason = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("createdAt").gte(from).lt(to)),
                Aggregation.group("reason").count().as("count"));
        for (Document row : mongoTemplate.aggregate(byReason, ReviewReport.class, Document.class).getMappedResults()) {
            ReportReason reason = enumValue(ReportReason.class, row.get("_id"));
            if (reason != null && row.get("count") instanceof Number c) {
                reports.merge(reason, c.longValue(), Long::sum);
            }
        }

        Map<ModerationFlag, Long> holds = new EnumMap<>(ModerationFlag.class);
        for (ModerationFlag flag : ModerationFlag.values()) {
            holds.put(flag, 0L);
        }
        Criteria heldInPeriod = Criteria.where("action").is(ModerationAction.AUTO_FLAGGED.name()).and("at").gte(from).lt(to);
        Aggregation byFlag = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("moderationHistory").elemMatch(heldInPeriod)),
                Aggregation.unwind("moderationHistory"),
                Aggregation.match(Criteria.where("moderationHistory.action").is(ModerationAction.AUTO_FLAGGED.name())
                        .and("moderationHistory.at").gte(from).lt(to)),
                Aggregation.unwind("moderationHistory.flags"),
                Aggregation.group("moderationHistory.flags").count().as("count"));
        for (Document row : mongoTemplate.aggregate(byFlag, Review.class, Document.class).getMappedResults()) {
            ModerationFlag flag = enumValue(ModerationFlag.class, row.get("_id"));
            if (flag != null && row.get("count") instanceof Number c) {
                holds.merge(flag, c.longValue(), Long::sum);
            }
        }

        long removed = mongoTemplate.count(new Query(Criteria.where("moderationHistory").elemMatch(
                Criteria.where("action").is(ModerationAction.REMOVED.name()).and("at").gte(from).lt(to))), Review.class);
        return new ReviewFlagCounts(reports, holds, removed);
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, Object value) {
        if (!(value instanceof String name)) {
            return null;
        }
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
