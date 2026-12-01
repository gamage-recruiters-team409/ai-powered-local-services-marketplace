package com.gamagerecruiters.marketplace.modules.moderation.initializer;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.moderation.ai.AiInteractionLog;

/**
 * Non-destructive index initializer for {@code ai_interaction_logs} (AI-004). A 90-day TTL index on {@code createdAt}
 * expires old records automatically (SRS retention).
 */
@Component
@Profile("!test")
public class AiInteractionLogIndexInitializer {

    static final String TTL_INDEX = "createdAt_ttl";
    private static final long NINETY_DAYS_SECONDS = 90L * 24 * 60 * 60;

    private static final Logger log = LoggerFactory.getLogger(AiInteractionLogIndexInitializer.class);

    private final MongoTemplate mongoTemplate;

    public AiInteractionLogIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    @SuppressWarnings("removal")
    public void initializeIndexes() {
        if (!mongoTemplate.collectionExists(AiInteractionLog.COLLECTION)) {
            mongoTemplate.createCollection(AiInteractionLog.COLLECTION);
            log.info("Created MongoDB collection '{}'.", AiInteractionLog.COLLECTION);
        }
        mongoTemplate.indexOps(AiInteractionLog.class).ensureIndex(new Index()
                .on("createdAt", org.springframework.data.domain.Sort.Direction.ASC)
                .expire(NINETY_DAYS_SECONDS, TimeUnit.SECONDS)
                .named(TTL_INDEX));
        log.info("ai_interaction_logs indexes verified.");
    }
}
