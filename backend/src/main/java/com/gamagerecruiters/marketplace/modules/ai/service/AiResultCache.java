package com.gamagerecruiters.marketplace.modules.ai.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiCacheRecord;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiCacheRepository;

@Service
public class AiResultCache {

    private static final Logger log = LoggerFactory.getLogger(AiResultCache.class);
    static final String COLLECTION_NAME = "ai_cache";

    private final MongoTemplate mongoTemplate;
    private final AiCacheRepository cacheRepository;
    private final int disputeSummaryTtlHours;
    private final int listingDescriptionTtlHours;

    public AiResultCache(
            MongoTemplate mongoTemplate,
            AiCacheRepository cacheRepository,
            @Value("${app.ai.cache.dispute-summary-ttl-hours:24}") int disputeSummaryTtlHours,
            @Value("${app.ai.cache.listing-description-ttl-hours:720}") int listingDescriptionTtlHours
    ) {
        this.mongoTemplate = mongoTemplate;
        this.cacheRepository = cacheRepository;
        this.disputeSummaryTtlHours = Math.max(1, disputeSummaryTtlHours);
        this.listingDescriptionTtlHours = Math.max(1, listingDescriptionTtlHours);
    }

    public int getTtlHours(AiFeature feature) {
        if (feature == AiFeature.DISPUTE_SUMMARY) {
            return disputeSummaryTtlHours;
        } else if (feature == AiFeature.LISTING_DESCRIPTION_ASSISTANT) {
            return listingDescriptionTtlHours;
        }
        return disputeSummaryTtlHours;
    }

    public static String computeHash(String input, String context) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String combined = (input != null ? input : "") + "\n---\n" + (context != null ? context : "");
            byte[] hash = digest.digest(combined.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    public static String buildCacheKey(AiFeature feature, String hash) {
        return feature.getFeatureId() + ":" + hash;
    }

    public record CachedResult(String content, Instant createdAt) {
    }

    public Optional<String> get(AiFeature feature, String promptAndContextHash) {
        return getEntry(feature, promptAndContextHash).map(CachedResult::content);
    }

    public Optional<CachedResult> getEntry(AiFeature feature, String promptAndContextHash) {
        String key = buildCacheKey(feature, promptAndContextHash);
        Optional<AiCacheRecord> recordOpt = cacheRepository.findByKey(key);
        if (recordOpt.isEmpty()) {
            return Optional.empty();
        }

        AiCacheRecord record = recordOpt.get();
        Instant expiresAt = record.getExpiresAt() != null
                ? record.getExpiresAt()
                : record.getCreatedAt().plus(getTtlHours(feature), ChronoUnit.HOURS);
        if (Instant.now().isAfter(expiresAt)) {
            mongoTemplate.remove(
                    Query.query(Criteria.where("key").is(key).and("createdAt").is(record.getCreatedAt())),
                    COLLECTION_NAME
            );
            return Optional.empty();
        }

        if (record.getContent() == null) {
            return Optional.empty();
        }
        return Optional.of(new CachedResult(record.getContent(), record.getCreatedAt()));
    }

    public void put(AiFeature feature, String promptAndContextHash, String content) {
        String key = buildCacheKey(feature, promptAndContextHash);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(getTtlHours(feature), ChronoUnit.HOURS);
        Query query = Query.query(Criteria.where("key").is(key));
        Update update = new Update()
                .set("content", content)
                .set("createdAt", now)
                .set("expiresAt", expiresAt);
        mongoTemplate.upsert(query, update, AiCacheRecord.class, COLLECTION_NAME);
    }
}
