package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationDelivery;

/**
 * Concurrency-safe, recoverable reminder claims (TL review F1).
 * <ol>
 *   <li>{@link #acquire}: the first run inserts the claim (PENDING, attempt 1). Later runs may take a PENDING claim
 *       over only after its {@code availableAt}; one conditional update decides, so two runs never hold it together.</li>
 *   <li>The holder calls WP06 {@code deliverOnce} with the claim ID as delivery key.</li>
 *   <li>{@link #finish}: DELIVERED / ALREADY_DELIVERED -> SENT; RECIPIENT_INACTIVE -> SKIPPED; FAILED -> stays PENDING
 *       with a backoff (10 min doubling, max 6 h), or FAILED after {@link #MAX_ATTEMPTS}.</li>
 * </ol>
 * A run that stops between steps leaves the claim PENDING; it is attempted again once the lease ends. Claims are
 * never deleted, and a retry after an unclear outcome is safe because WP06 ignores a repeated delivery key.
 */
@Component
public class ReminderClaims {

    private static final Logger log = LoggerFactory.getLogger(ReminderClaims.class);

    /** How long one attempt may hold the claim before another run may retry it. */
    static final Duration LEASE = Duration.ofMinutes(10);
    static final Duration FIRST_BACKOFF = Duration.ofMinutes(10);
    static final Duration MAX_BACKOFF = Duration.ofHours(6);
    static final int MAX_ATTEMPTS = 6;

    private final MongoTemplate mongoTemplate;

    public ReminderClaims(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Result of {@link #acquire}: the attempt to deliver now, or why there is none. */
    public record Acquire(ReminderClaim claim, boolean finished) {
        static Acquire held(ReminderClaim claim) {
            return new Acquire(claim, false);
        }

        static final Acquire FINISHED = new Acquire(null, true);
        static final Acquire BUSY = new Acquire(null, false);

        public boolean acquired() {
            return claim != null;
        }
    }

    public Acquire acquire(NotificationType type, String bookingId, String recipientId, Instant now) {
        String id = ReminderClaim.idOf(type, bookingId, recipientId);
        ReminderClaim claim = new ReminderClaim();
        claim.setId(id);
        claim.setType(type);
        claim.setBookingId(bookingId);
        claim.setRecipientId(recipientId);
        claim.setStatus(ReminderClaimStatus.PENDING);
        claim.setAttempts(1);
        claim.setAvailableAt(now.plus(LEASE));
        claim.setClaimedAt(now);
        try {
            return Acquire.held(mongoTemplate.insert(claim));
        } catch (DuplicateKeyException exists) {
            // Retry only a PENDING claim whose lease or backoff has ended; one conditional update decides the winner
            Query retryable = new Query(Criteria.where("id").is(id)
                    .and("status").is(ReminderClaimStatus.PENDING)
                    .and("availableAt").lte(now));
            Update next = new Update().inc("attempts", 1).set("availableAt", now.plus(LEASE));
            ReminderClaim retry = mongoTemplate.findAndModify(retryable, next,
                    FindAndModifyOptions.options().returnNew(true), ReminderClaim.class);
            if (retry != null) {
                return Acquire.held(retry);
            }
            ReminderClaim current = mongoTemplate.findById(id, ReminderClaim.class);
            return current != null && current.getStatus() != null && current.getStatus().finished()
                    ? Acquire.FINISHED
                    : Acquire.BUSY;
        }
    }

    /**
     * Records the WP06 outcome of this attempt. Only the attempt that holds the claim can change it.
     *
     * @return the new status, or {@code null} when a newer attempt took the claim over meanwhile
     */
    public ReminderClaimStatus finish(ReminderClaim attempt, NotificationDelivery outcome, Instant now) {
        NotificationDelivery result = outcome == null ? NotificationDelivery.FAILED : outcome;
        ReminderClaimStatus status = switch (result) {
            case DELIVERED, ALREADY_DELIVERED -> ReminderClaimStatus.SENT;
            case RECIPIENT_INACTIVE -> ReminderClaimStatus.SKIPPED;
            case FAILED -> attempt.getAttempts() >= MAX_ATTEMPTS ? ReminderClaimStatus.FAILED : ReminderClaimStatus.PENDING;
        };
        Update update = new Update().set("status", status).set("lastOutcome", result.name());
        if (status.finished()) {
            update.set("finishedAt", now).unset("availableAt");
        } else {
            update.set("availableAt", now.plus(backoff(attempt.getAttempts())));
        }
        Query mine = new Query(Criteria.where("id").is(attempt.getId())
                .and("status").is(ReminderClaimStatus.PENDING)
                .and("attempts").is(attempt.getAttempts()));
        if (mongoTemplate.updateFirst(mine, update, ReminderClaim.class).getMatchedCount() == 0) {
            log.info("event=COMPLETION_REMINDER_ATTEMPT_SUPERSEDED claimId={} attempt={}", attempt.getId(),
                    attempt.getAttempts());
            return null;
        }
        if (status == ReminderClaimStatus.FAILED) {
            log.warn("event=COMPLETION_REMINDER_GAVE_UP type={} bookingId={} attempts={}", attempt.getType(),
                    attempt.getBookingId(), attempt.getAttempts());
        }
        return status;
    }

    /** 10 min, 20 min, 40 min, ... capped at 6 h. */
    static Duration backoff(int attempts) {
        int doublings = Math.max(0, Math.min(attempts - 1, 10));
        Duration delay = FIRST_BACKOFF.multipliedBy(1L << doublings);
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }
}
