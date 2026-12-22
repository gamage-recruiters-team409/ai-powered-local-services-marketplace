package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Instant;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** Saves and reads {@link ReminderCursor}s (one per reminder step). */
@Component
public class ReminderCursors {

    private final MongoTemplate mongoTemplate;

    public ReminderCursors(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** The saved position, or {@code null} to start from the beginning. */
    public ReminderCursor get(String step) {
        ReminderCursor cursor = mongoTemplate.findById(step, ReminderCursor.class);
        return cursor == null || cursor.getLastValue() == null ? null : cursor;
    }

    public void save(String step, Instant lastValue, String lastId, Instant now) {
        mongoTemplate.upsert(new Query(Criteria.where("id").is(step)),
                new Update().set("lastValue", lastValue).set("lastId", lastId).set("updatedAt", now),
                ReminderCursor.class);
    }

    /** The end was reached: the next run starts from the beginning. */
    public void reset(String step, Instant now) {
        mongoTemplate.upsert(new Query(Criteria.where("id").is(step)),
                new Update().unset("lastValue").unset("lastId").set("updatedAt", now),
                ReminderCursor.class);
    }
}
