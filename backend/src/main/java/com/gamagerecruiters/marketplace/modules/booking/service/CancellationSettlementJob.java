package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Clock;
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
 * PENDING (one document write). This job then, in the background (no HTTP request, no logged-in user, no open
 * transaction – as WP07 requires):</p>
 * <ol>
 *   <li>reads PENDING snapshots, oldest cancellation first;</li>
 *   <li>calls WP07 with the stored amounts and the fixed key {@code cancel-<bookingId>};</li>
 *   <li>marks the snapshot ACCEPTED only after WP07 returned, with a conditional update (still PENDING), so two
 *       runs at the same time cannot both mark it and nothing else in the booking is overwritten.</li>
 * </ol>
 * A failed call leaves the booking PENDING and it is tried again on the next run with the same values; WP07's
 * idempotency (same key, same amounts) means a repeated call never creates a second settlement, refund or
 * penalty. Switch off with {@code booking.cancellation-settlement.enabled=false}.
 */
@Component
public class CancellationSettlementJob {

    private static final Logger log = LoggerFactory.getLogger(CancellationSettlementJob.class);

    static final String STATUS_FIELD = "cancellationSettlement.settlementStatus";
    static final String ACCEPTED_AT_FIELD = "cancellationSettlement.settlementAcceptedAt";
    static final String CANCELLED_AT_FIELD = "cancellationSettlement.cancelledAt";
    static final int BATCH_SIZE = 50;

    /** Result of one run. {@code waiting}: PENDING settlements left because WP07 is not connected yet. */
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
        List<Booking> pending = mongoTemplate.find(pendingQuery(), Booking.class);
        if (pending.isEmpty()) {
            return new Result(0, 0, 0);
        }
        CancellationSettlementPort port = settlementPort.getIfAvailable();
        if (port == null) {
            if (!unavailableLogged) {
                log.warn("event=CANCELLATION_SETTLEMENT_WAITING reason=WP07_NOT_CONNECTED pending={}", pending.size());
                unavailableLogged = true;
            }
            return new Result(0, 0, pending.size());
        }
        unavailableLogged = false;

        int accepted = 0;
        int failed = 0;
        for (Booking booking : pending) {
            CancellationFinancialSnapshot snapshot = booking.getCancellationSettlement();
            try {
                port.settleBookingCancellation(booking.getId(), snapshot.refundAmount(), snapshot.penaltyAmount(),
                        CancellationSettlementPort.idempotencyKey(booking.getId()));
            } catch (RuntimeException e) {
                failed++;
                log.warn("event=CANCELLATION_SETTLEMENT_RETRY_LATER bookingId={} cause={}", booking.getId(),
                        e.getClass().getSimpleName());
                continue;
            }
            if (markAccepted(booking.getId())) {
                accepted++;
                log.info("event=CANCELLATION_SETTLEMENT_ACCEPTED bookingId={} refund={} penalty={}", booking.getId(),
                        snapshot.refundAmount(), snapshot.penaltyAmount());
            }
        }
        return new Result(accepted, failed, 0);
    }

    static Query pendingQuery() {
        return new Query(Criteria.where(STATUS_FIELD).is(CancellationSettlementStatus.PENDING))
                .with(Sort.by(Sort.Order.asc(CANCELLED_AT_FIELD), Sort.Order.asc("id")))
                .limit(BATCH_SIZE);
    }

    /**
     * PENDING → ACCEPTED only if still PENDING (another run may have done it). The version is increased, so a
     * booking object loaded before this update cannot be saved over it (optimistic locking).
     */
    private boolean markAccepted(String bookingId) {
        Instant now = Instant.now(clock);
        Query query = new Query(Criteria.where("id").is(bookingId)
                .and(STATUS_FIELD).is(CancellationSettlementStatus.PENDING));
        Update update = new Update()
                .set(STATUS_FIELD, CancellationSettlementStatus.ACCEPTED)
                .set(ACCEPTED_AT_FIELD, now)
                .inc("version", 1);
        return mongoTemplate.updateFirst(query, update, Booking.class).getModifiedCount() > 0;
    }
}
