package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Instant;
import java.util.Date;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.mongodb.client.result.UpdateResult;

/**
 * Customer-level serialisation point for booking creation (PR #73 review F1), the same mechanism as
 * {@link ProviderBookingGuard} but keyed by the customer.
 *
 * <p>Every booking-creation transaction (single request or recurring series) writes the customer's guard
 * document in {@code booking_customer_guards} before it checks the cancellation limit and inserts. Two
 * transactions of the same customer – even for different providers – therefore write the same document: MongoDB
 * lets only one proceed and aborts the other with a WriteConflict; the retry runs on a fresh snapshot that
 * already contains the committed booking, so the pending-request limit cannot be exceeded.
 */
@Component
public class CustomerBookingGuard {

    static final String COLLECTION = "booking_customer_guards";

    private final MongoTemplate mongoTemplate;

    public CustomerBookingGuard(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Called before the transaction starts: creates the customer's guard document if missing. */
    public void ensureExists(String customerId, Instant now) {
        mongoTemplate.upsert(
                Query.query(Criteria.where("_id").is(customerId)),
                new Update().setOnInsert("version", 0L).setOnInsert("createdAt", Date.from(now)),
                COLLECTION);
    }

    /** Must be called inside the booking-creation transaction, before the cancellation-limit check. */
    public void claim(String customerId, Instant now) {
        UpdateResult result = mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(customerId)),
                new Update().inc("version", 1).set("updatedAt", Date.from(now)),
                COLLECTION);
        if (result.getMatchedCount() != 1) {
            throw new IllegalStateException("Booking guard document missing for customer " + customerId);
        }
    }
}
