package com.gamagerecruiters.marketplace.modules.ai.initializer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;

/**
 * Creates and verifies MongoDB indexes for the shared AI foundation:
 * - {@code ai_usage}: unique index on (userId, featureId, day) and TTL index on updatedAt.
 * - {@code ai_cache}: unique index on key and TTL index on createdAt.
 *
 * Non-destructive: verifies existing indexes and never drops indexes.
 */
@Component
@Profile("!test")
public class AiIndexInitializer {

    public static final String AI_USAGE = "ai_usage";
    public static final String AI_CACHE = "ai_cache";

    public static final List<String> EXPECTED_USAGE_INDEXES = List.of(
            "userId_1_featureId_1_day_1",
            "updatedAt_1"
    );

    public static final List<String> EXPECTED_CACHE_INDEXES = List.of(
            "key_1",
            "createdAt_1",
            "expiresAt_1"
    );

    private static final Logger log = LoggerFactory.getLogger(AiIndexInitializer.class);

    private final MongoTemplate mongoTemplate;

    public AiIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        try {
            initUsageIndexes(mongoTemplate.getCollection(AI_USAGE));
            initCacheIndexes(mongoTemplate.getCollection(AI_CACHE));
            log.info("AI collections (ai_usage, ai_cache) index initialization verified successfully");
        } catch (Exception ex) {
            log.error("Failed to initialize AI collections indexes", ex);
            throw new IllegalStateException("Failed to initialize AI collection indexes", ex);
        }
    }

    public static void initUsageIndexes(MongoCollection<Document> collection) {
        collection.createIndex(
                Indexes.compoundIndex(
                        Indexes.ascending("userId"),
                        Indexes.ascending("featureId"),
                        Indexes.ascending("day")
                ),
                new IndexOptions().name("userId_1_featureId_1_day_1").unique(true)
        );

        collection.createIndex(
                Indexes.ascending("updatedAt"),
                new IndexOptions().name("updatedAt_1").expireAfter(3L, TimeUnit.DAYS)
        );

        List<String> present = new ArrayList<>();
        collection.listIndexes().forEach(idx -> present.add(idx.getString("name")));
        List<String> missing = EXPECTED_USAGE_INDEXES.stream().filter(name -> !present.contains(name)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Missing ai_usage indexes: " + missing);
        }
    }

    public static void initCacheIndexes(MongoCollection<Document> collection) {
        collection.createIndex(
                Indexes.ascending("key"),
                new IndexOptions().name("key_1").unique(true)
        );

        collection.createIndex(
                Indexes.ascending("createdAt"),
                new IndexOptions().name("createdAt_1").expireAfter(30L, TimeUnit.DAYS)
        );

        collection.createIndex(
                Indexes.ascending("expiresAt"),
                new IndexOptions().name("expiresAt_1").expireAfter(0L, TimeUnit.SECONDS)
        );

        List<String> present = new ArrayList<>();
        collection.listIndexes().forEach(idx -> present.add(idx.getString("name")));
        List<String> missing = EXPECTED_CACHE_INDEXES.stream().filter(name -> !present.contains(name)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Missing ai_cache indexes: " + missing);
        }
    }
}
