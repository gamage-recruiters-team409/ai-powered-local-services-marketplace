package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.port.CancellationSettlementPort;

/**
 * Hands paid cancellations over to WP07 (durable outbox, agreed with WP07 on 01/12/2026).
 *
 * <p>A paid cancellation is saved together with its {@link CancellationFinancialSnapshot} in settlement status
 * PENDING (one document write), due for a first attempt at once. This job then, in the background (no HTTP request,
 * no logged-in user, no open transaction – as WP07 requires):</p>
 * <ol>
 *   <li>reads PENDING settlements that are due ({@code settlementNextAttemptAt} not in the future), the longest
 *       waiting first, at most {@value #BATCH_SIZE} per run;</li>
 *   <li>calls WP07 with the stored amounts and the fixed key {@code cancel-<bookingId>};</li>
 *   <li>marks the snapshot ACCEPTED only after WP07 returned, with a conditional update (still PENDING), so two
 *       runs at the same time cannot both mark it and nothing else in the booking is overwritten.</li>
 * </ol>
 *
 * <p><b>Retry with back-off (no starvation).</b> A failed attempt – the WP07 call or saving the ACCEPTED mark –
 * moves that booking's next attempt into the future (1 min, 2, 4 … at most 6 h) and counts it. A booking that keeps
 * failing therefore leaves the batch, and newer due settlements are handed over in the following runs; it is still
 * retried for as long as it is PENDING, with the same values. WP07's idempotency (same key, same amounts) means a
 * repeated call never creates a second settlement, refund or penalty. After {@value #ATTENTION_AFTER_ATTEMPTS}
 * failed attempts every further failure is logged as needing attention. Switch off with
 * {@code booking.cancellation-settlement.enabled=false}.</p>
 */
@Component
public class CancellationSettlementJob {

    private static final Logger log = LoggerFactory.getLogger(CancellationSettlementJob.class);

    static final String STATUS_FIELD = "cancellationSettlement.settlementStatus";
    static final String ACCEPTED_AT_FIELD = "cancellationSettlement.settlementAcceptedAt";
    static final String NEXT_ATTEMPT_FIELD = "settlementNextAttemptAt";
    static final String ATTEMPTS_FIELD = "settlementAttempts";
    public static final int BATCH_SIZE = 50;
    static final Duration FIRST_RETRY_DELAY = Duration.ofMinutes(1);
    static final Duration MAX_RETRY_DELAY = Duration.ofHours(6);
    static final int ATTENTION_AFTER_ATTEMPTS = 10;

    /** Result of one run. {@code waiting}: due settlements left because WP07 is not connected yet. */
    public record Result(int accepted, int failed, int waiting) {
    }

    private final MongoTemplate mongoTemplate;
    private final ObjectProvider<CancellationSettlementPort> settlementPort;
    private final Clock clock;
    private final boolean enabled;
    private boolean unavailableLogged;

    @Autowired
    public CancellationSettlementJob(MongoTemplate mongoTemplate,
                                     ObjectProvider<CancellationSettlementPort> settlementPort,
                                     @Value("${booking.cancellation-settlement.enabled:true}") boolean enabled) {
        this(mongoTemplate, settlementPort, Clock.systemUTC(), enabled);
    }

    CancellationSettlementJob(MongoTemplate mongoTemplate, ObjectProvider<CancellationSettlementPort> settlementPort,
                              Clock clock, boolean enabled) {
        this.mongoTemplate = mongoTemplate;
        this.settlementPort = settlementPort;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${booking.cancellation-settlement.interval:PT30S}",
            initialDelayString = "${booking.cancellation-settlement.initial-delay:PT30S}")
    public void scheduledRun() {
        if (!enabled) {
            return;
        }
        try {
            Result result = run();
            if (result.accepted() + result.failed() > 0) {
                log.info("event=CANCELLATION_SETTLEMENT_RUN accepted={} failed={}", result.accepted(),
                        result.failed());
            }
        } catch (RuntimeException e) {
            log.error("event=CANCELLATION_SETTLEMENT_RUN_FAILED cause={}", e.getClass().getSimpleName(), e);
        }
    }

    public Result run() {
        Instant now = Instant.now(clock);
        List<Booking> due = mongoTemplate.find(dueQuery(now), Booking.class);
        if (due.isEmpty()) {
            return new Result(0, 0, 0);
        }
        CancellationSettlementPort port = settlementPort.getIfAvailable();
        if (port == null) {
            if (!unavailableLogged) {
                log.warn("event=CANCELLATION_SETTLEMENT_WAITING reason=WP07_NOT_CONNECTED due={}", due.size());
                unavailableLogged = true;
            }
            return new Result(0, 0, due.size());
        }
        unavailableLogged = false;

        int accepted = 0;
        int failed = 0;
        for (Booking booking : due) {
            CancellationFinancialSnapshot snapshot = booking.getCancellationSettlement();
            try {
                port.settleBookingCancellation(booking.getId(), snapshot.refundAmount(), snapshot.penaltyAmount(),
                        CancellationSettlementPort.idempotencyKey(booking.getId()));
                if (markAccepted(booking.getId(), now)) {
                    accepted++;
                    log.info("event=CANCELLATION_SETTLEMENT_ACCEPTED bookingId={} refund={} penalty={}",
                            booking.getId(), snapshot.refundAmount(), snapshot.penaltyAmount());
                }
            } catch (RuntimeException e) {
                // WP07 refused / was unreachable, or the ACCEPTED mark could not be saved: try this one later and
                // go on with the others (the repeated WP07 call is idempotent).
                failed++;
                retryLater(booking, now, e);
            }
        }
        return new Result(accepted, failed, 0);
    }

    /**
     * Due PENDING settlements: next attempt not in the future (a missing time counts as due), the longest waiting
     * first, then by id. Index {@code (cancellationSettlement.settlementStatus, settlementNextAttemptAt, _id)}.
     */
    static Query dueQuery(Instant now) {
        return new Query(Criteria.where(STATUS_FIELD).is(CancellationSettlementStatus.PENDING)
                .and(NEXT_ATTEMPT_FIELD).not().gt(now))
                .with(Sort.by(Sort.Order.asc(NEXT_ATTEMPT_FIELD), Sort.Order.asc("id")))
                .limit(BATCH_SIZE);
    }

    /** Back-off after {@code attempts} failed attempts: 1 min × 2^(attempts-1), at most 6 h. */
    static Duration retryDelay(int attempts) {
        int doublings = Math.max(0, Math.min(attempts - 1, 20));
        Duration delay = FIRST_RETRY_DELAY.multipliedBy(1L << doublings);
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    /**
     * PENDING → ACCEPTED only if still PENDING (another run may have done it). The version is increased, so a
     * booking object loaded before this update cannot be saved over it (optimistic locking).
     */
    private boolean markAccepted(String bookingId, Instant now) {
        Query query = new Query(Criteria.where("id").is(bookingId)
                .and(STATUS_FIELD).is(CancellationSettlementStatus.PENDING));
        Update update = new Update()
                .set(STATUS_FIELD, CancellationSettlementStatus.ACCEPTED)
                .set(ACCEPTED_AT_FIELD, now)
                .inc("version", 1);
        return mongoTemplate.updateFirst(query, update, Booking.class).getModifiedCount() > 0;
    }

    /** Counts the failed attempt and moves the next one into the future (only while still PENDING). */
    private void retryLater(Booking booking, Instant now, RuntimeException cause) {
        int attempts = (booking.getSettlementAttempts() == null ? 0 : booking.getSettlementAttempts()) + 1;
        Instant next = now.plus(retryDelay(attempts));
        if (attempts >= ATTENTION_AFTER_ATTEMPTS) {
            log.error("event=CANCELLATION_SETTLEMENT_NEEDS_ATTENTION bookingId={} attempts={} cause={}",
                    booking.getId(), attempts, cause.getClass().getSimpleName());
        } else {
            log.warn("event=CANCELLATION_SETTLEMENT_RETRY_LATER bookingId={} attempts={} nextAttemptAt={} cause={}",
                    booking.getId(), attempts, next, cause.getClass().getSimpleName());
        }
        try {
            Query query = new Query(Criteria.where("id").is(booking.getId())
                    .and(STATUS_FIELD).is(CancellationSettlementStatus.PENDING));
            Update update = new Update()
                    .set(ATTEMPTS_FIELD, attempts)
                    .set(NEXT_ATTEMPT_FIELD, next)
                    .inc("version", 1);
            mongoTemplate.updateFirst(query, update, Booking.class);
        } catch (RuntimeException e) {
            // The database is failing too: this booking is due again next run; the others in this run go on.
            log.warn("event=CANCELLATION_SETTLEMENT_RETRY_NOT_SAVED bookingId={} cause={}", booking.getId(),
                    e.getClass().getSimpleName());
        }
    }
}
