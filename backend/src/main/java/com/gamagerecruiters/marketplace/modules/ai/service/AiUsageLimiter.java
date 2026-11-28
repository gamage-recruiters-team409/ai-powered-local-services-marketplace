package com.gamagerecruiters.marketplace.modules.ai.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiUsageRecord;
import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiUsageRepository;

@Service
public class AiUsageLimiter {

    private static final Logger log = LoggerFactory.getLogger(AiUsageLimiter.class);
    static final String COLLECTION_NAME = "ai_usage";

    private final MongoTemplate mongoTemplate;
    private final AiUsageRepository usageRepository;
    private final int disputeSummaryDailyLimit;
    private final int listingDescriptionDailyLimit;

    public AiUsageLimiter(
            MongoTemplate mongoTemplate,
            AiUsageRepository usageRepository,
            @Value("${app.ai.limits.dispute-summary.daily-per-user:30}") int disputeSummaryDailyLimit,
            @Value("${app.ai.limits.listing-description.daily-per-user:5}") int listingDescriptionDailyLimit
    ) {
        this.mongoTemplate = mongoTemplate;
        this.usageRepository = usageRepository;
        this.disputeSummaryDailyLimit = Math.max(0, disputeSummaryDailyLimit);
        this.listingDescriptionDailyLimit = Math.max(0, listingDescriptionDailyLimit);
    }

    public int getDailyLimit(AiFeature feature) {
        if (feature == AiFeature.DISPUTE_SUMMARY) {
            return disputeSummaryDailyLimit;
        } else if (feature == AiFeature.LISTING_DESCRIPTION_ASSISTANT) {
            return listingDescriptionDailyLimit;
        }
        return 0;
    }

    /**
     * Attempts to atomically reserve a single usage unit for the given user and feature.
     * Throws AiLimitReachedException if the daily quota is exhausted.
     *
     * @param userId  authenticated user ID
     * @param feature AI feature being invoked
     * @return true if successfully reserved
     * @throws AiLimitReachedException if the daily quota is reached
     */
    public boolean reserve(String userId, AiFeature feature) {
        if (!tryReserve(userId, feature)) {
            long retryAfterSeconds = secondsUntilMidnightUtc();
            throw new AiLimitReachedException("Daily AI limit reached for " + feature.name(), retryAfterSeconds);
        }
        return true;
    }

    /**
     * Non-throwing variant that returns false when the daily quota is reached.
     */
    public boolean tryReserve(String userId, AiFeature feature) {
        int limit = getDailyLimit(feature);
        if (limit <= 0) {
            return false;
        }
        String day = todayUtc();
        Query query = Query.query(Criteria.where("userId").is(userId)
                .and("featureId").is(feature.getFeatureId())
                .and("day").is(day)
                .and("count").lt(limit));
        Update update = new Update()
                .inc("count", 1)
                .set("updatedAt", Instant.now());

        try {
            AiUsageRecord record = mongoTemplate.findAndModify(
                    query,
                    update,
                    FindAndModifyOptions.options().upsert(true).returnNew(true),
                    AiUsageRecord.class,
                    COLLECTION_NAME
            );
            return record != null;
        } catch (DuplicateKeyException ex) {
            // Document already exists and count was >= limit, OR two parallel requests raced on initial upsert.
            // Retry once strictly as an update without upsert:
            AiUsageRecord record = mongoTemplate.findAndModify(
                    query,
                    update,
                    FindAndModifyOptions.options().returnNew(true),
                    AiUsageRecord.class,
                    COLLECTION_NAME
            );
            return record != null;
        }
    }

    /**
     * Decrements the usage count by 1 if the AI generation failed, releasing the unit back to the user.
     */
    public void release(String userId, AiFeature feature) {
        String day = todayUtc();
        Query query = Query.query(Criteria.where("userId").is(userId)
                .and("featureId").is(feature.getFeatureId())
                .and("day").is(day)
                .and("count").gt(0));
        Update update = new Update()
                .inc("count", -1)
                .set("updatedAt", Instant.now());
        mongoTemplate.updateFirst(query, update, AiUsageRecord.class, COLLECTION_NAME);
    }

    /**
     * Returns remaining requests for the user today, or 0 if limit reached.
     */
    public Integer getRemainingToday(String userId, AiFeature feature) {
        int limit = getDailyLimit(feature);
        if (limit <= 0) {
            return 0;
        }
        String day = todayUtc();
        Optional<AiUsageRecord> record = usageRepository.findByUserIdAndFeatureIdAndDay(userId, feature.getFeatureId(), day);
        int used = record.map(AiUsageRecord::getCount).orElse(0);
        return Math.max(0, limit - used);
    }

    static String todayUtc() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    static long secondsUntilMidnightUtc() {
        Instant now = Instant.now();
        ZonedDateTime nextMidnight = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
        return Math.max(1, Duration.between(now, nextMidnight).toSeconds());
    }
}
