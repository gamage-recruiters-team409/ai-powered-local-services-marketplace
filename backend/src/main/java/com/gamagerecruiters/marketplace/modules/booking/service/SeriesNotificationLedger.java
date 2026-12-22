package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Instant;
import java.util.Date;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingSeries;

/**
 * Stable "notify once per series" record (PR #73 review F2). The visits of a recurring booking expire together,
 * but they may be processed in different expiry runs (batch limits, a skipped visit retried later). Before
 * notifying, the job marks the event on the series document with a conditional update; only the call that
 * changes the document sends the notification, so the series is notified once however the visits are processed.
 */
@Component
public class SeriesNotificationLedger {

    /** The series events that are notified once. */
    public enum Event {
        REQUEST_EXPIRED,
        PAYMENT_EXPIRED
    }

    private final MongoTemplate mongoTemplate;

    public SeriesNotificationLedger(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** True only the first time this event is marked for this series (atomic, safe across runs and instances). */
    public boolean markOnce(String seriesId, Event event, Instant at) {
        String field = "notified." + event.name();
        return mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(seriesId).and(field).exists(false)),
                new Update().set(field, Date.from(at)),
                BookingSeries.class).getModifiedCount() == 1;
    }
}
