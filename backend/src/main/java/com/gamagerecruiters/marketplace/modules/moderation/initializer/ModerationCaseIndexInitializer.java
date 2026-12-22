package com.gamagerecruiters.marketplace.modules.moderation.initializer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;

/**
 * Non-destructive index initializer for {@code moderation_cases} (FR-ADM-005):
 * <ul>
 *   <li>{@code (status ASC, createdAt DESC)} — the queue, newest pending first.</li>
 *   <li>{@code (contentType ASC)} — filter by content type.</li>
 *   <li>{@code (aiScore DESC)} — order / filter by AI risk.</li>
 *   <li>partial unique {@code (contentType, contentRef, reporterId)} where {@code status = PENDING} — one open case per
 *       content per reporter (dedupe), while still allowing a new case once an earlier one is decided.</li>
 * </ul>
 */
@Component
@Profile("!test")
public class ModerationCaseIndexInitializer {

    static final String DEDUPE_INDEX = "uniq_open_report_per_content_reporter";

    private static final Logger log = LoggerFactory.getLogger(ModerationCaseIndexInitializer.class);

    private final MongoTemplate mongoTemplate;

    public ModerationCaseIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        if (!mongoTemplate.collectionExists(ModerationCase.COLLECTION)) {
            mongoTemplate.createCollection(ModerationCase.COLLECTION);
            log.info("Created MongoDB collection '{}'.", ModerationCase.COLLECTION);
        }
        ensure(new Index().on("status", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
                .named("status_1_createdAt_-1"));
        ensure(new Index().on("contentType", Sort.Direction.ASC).named("contentType_1"));
        ensure(new Index().on("aiScore", Sort.Direction.DESC).named("aiScore_-1"));
        ensure(new Index()
                .on("contentType", Sort.Direction.ASC)
                .on("contentRef", Sort.Direction.ASC)
                .on("reporterId", Sort.Direction.ASC)
                .unique()
                .partial(PartialIndexFilter.of(Criteria.where("status").is(CaseStatus.PENDING.name())))
                .named(DEDUPE_INDEX));
        log.info("moderation_cases indexes verified.");
    }

    @SuppressWarnings("removal")
    private void ensure(Index index) {
        mongoTemplate.indexOps(ModerationCase.class).ensureIndex(index);
    }
}
