package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;

/**
 * Conditional persistence operations for recurring Checkout reservations.
 *
 * No gateway requests are submitted by this service.
 * Ambiguous gateway outcomes must retain their reservation.
 */
@Service
public class RecurringSeriesCheckoutReservationService {

    private final MongoTemplate mongoTemplate;

    public RecurringSeriesCheckoutReservationService(
            MongoTemplate mongoTemplate) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
    }

    public RecurringSeriesPayment findById(String paymentId) {

        requireIdentifier(paymentId);

        return mongoTemplate.findById(
                paymentId,
                RecurringSeriesPayment.class);
    }

    /**
     * Returns a reservation token only when this caller wins
     * the atomic reservation update.
     */
    public String tryReserve(String paymentId) {

        requireIdentifier(paymentId);

        Instant now = Instant.now();

        String token = UUID.randomUUID().toString();

        Criteria criteria = unreservedPayment(paymentId)
                .and("plan.paymentDueAt").gte(now)
                .and("createdAt").lte(now)
                .and("updatedAt").lte(now);

        Update update = new Update()
                .set("checkoutReservationToken", token)
                .set("checkoutReservedAt", now)
                .set("checkoutSubmissionStarted", false)
                .set("updatedAt", now);

        return apply(criteria, update) ? token : null;
    }

    /**
     * Records submission intent before contacting the gateway.
     * Only the reservation owner can perform this transition.
     */
    public boolean markSubmissionStarted(
            String paymentId,
            String token) {

        requireIdentifier(paymentId);
        requireToken(token);

        Instant now = Instant.now();

        Criteria criteria = reservedPayment(paymentId, token)
                .and("checkoutSubmissionStarted").is(false)
                .and("checkoutReservedAt").lte(now)
                .and("plan.paymentDueAt").gte(now)
                .and("updatedAt").lte(now);

        Update update = new Update()
                .set("checkoutSubmissionStarted", true)
                .set("updatedAt", now);

        return apply(criteria, update);
    }

    /**
     * Releases a reservation only before submission has started.
     *
     * A timeout or missing gateway recovery result is not
     * sufficient evidence to release a submitted reservation.
     */
    public boolean releaseUnsubmittedReservation(
            String paymentId,
            String token) {

        requireIdentifier(paymentId);
        requireToken(token);

        Instant now = Instant.now();

        Criteria criteria = reservedPayment(paymentId, token)
                .and("checkoutSubmissionStarted").is(false)
                .and("checkoutReservedAt").lte(now)
                .and("updatedAt").lte(now);

        return apply(criteria, clearReservation(now));
    }

    /**
     * Attaches a session returned by the trusted gateway workflow.
     *
     * Recovery may attach an existing session after the payment
     * deadline. Attachment alone never confirms payment capture.
     */
    public boolean attachSession(
            String paymentId,
            String token,
            String sessionId) {

        requireIdentifier(paymentId);
        requireToken(token);
        requireSessionId(sessionId);

        Instant now = Instant.now();

        Criteria criteria = reservedPayment(paymentId, token)
                .and("checkoutSubmissionStarted").is(true)
                .and("checkoutReservedAt").lte(now)
                .and("updatedAt").lte(now);

        Update update = clearReservation(now)
                .set("gatewayRef", sessionId);

        return apply(criteria, update);
    }

    private Criteria initialPayment(String paymentId) {

        return Criteria.where("_id").is(paymentId)
                .and("status")
                .is(RecurringSeriesPayment.Status.INITIATED)
                .and("gatewayRef").is(null)
                .and("gatewayPaymentIntentId").is(null)
                .and("paidAt").is(null);
    }

    private Criteria unreservedPayment(String paymentId) {

        return initialPayment(paymentId)
                .and("checkoutReservationToken").is(null)
                .and("checkoutReservedAt").is(null)
                .and("checkoutSubmissionStarted").is(null);
    }

    private Criteria reservedPayment(
            String paymentId,
            String token) {

        return initialPayment(paymentId)
                .and("checkoutReservationToken").is(token);
    }

    private Update clearReservation(Instant now) {

        return new Update()
                .unset("checkoutReservationToken")
                .unset("checkoutReservedAt")
                .unset("checkoutSubmissionStarted")
                .set("updatedAt", now);
    }

    private boolean apply(Criteria criteria, Update update) {

        var result = mongoTemplate.updateFirst(
                Query.query(criteria),
                update,
                RecurringSeriesPayment.class);

        if (!result.wasAcknowledged()) {
            throw new IllegalStateException(
                    "Series Checkout update was not acknowledged");
        }

        return result.getMatchedCount() == 1
                && result.getModifiedCount() == 1;
    }

    private static void requireIdentifier(String paymentId) {

        if (paymentId == null
                || !paymentId.matches(
                        "wp07-series-[0-9a-f]{8}-[0-9a-f]{4}-"
                        + "[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {

            throw new IllegalArgumentException(
                    "Invalid recurring series payment ID");
        }
    }

    private static void requireToken(String token) {

        if (token == null
                || !token.matches(
                        "[0-9a-f]{8}-[0-9a-f]{4}-"
                        + "[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {

            throw new IllegalArgumentException(
                    "Invalid Checkout reservation token");
        }
    }

    private static void requireSessionId(String sessionId) {

        if (sessionId == null
                || !sessionId.matches("cs_[A-Za-z0-9_]+")) {

            throw new IllegalArgumentException(
                    "Invalid Stripe Checkout Session ID");
        }
    }
}
