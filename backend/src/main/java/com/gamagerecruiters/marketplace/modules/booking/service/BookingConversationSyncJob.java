package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.messaging.service.BookingConversationLinkService;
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

/**
 * Hands the booking's conversation lifecycle over to WP06 messaging, recoverably.
 *
 * <p><b>Durable.</b> What has to be handed over is saved on the booking in the same write as the booking itself:
 * {@code conversationLinkPending} when a booking (or the first visit of a series) is created,
 * {@code conversationCompletionPending} + {@code conversationCompletedAt} when it becomes COMPLETED. A booking is
 * therefore never lost or rolled back because messaging is down, and the hand-over is never forgotten.</p>
 *
 * <p><b>Now, then retried.</b> Right after the commit {@link #syncNow(String)} tries once. A failure – including
 * the messaging service not being resolvable – is counted and retried by the scheduled run with back-off
 * (1 min, 2, 4 … at most 6 h). After {@value #ATTENTION_AFTER_ATTEMPTS} failures each further failure is logged as
 * needing attention. Each flag is cleared only after WP06 accepted that call, and only while still set.</p>
 *
 * <p><b>Retry-safe.</b> WP06 {@code linkBookingToConversation} / {@code recordBookingCompleted} are idempotent (an
 * already linked chat is not linked again and the "booking created" marker is written once; an existing completion
 * time is kept), so a repeated call – a retry, or the immediate try and the job running together – changes nothing.
 * The link is always sent before the completion, so a completed booking's chat is linked first.</p>
 *
 * <p><b>Evidence kept.</b> While a link is waiting, {@code BookingFacade.hasPendingConversationLink(customerId,
 * providerId)} tells WP06 retention that the customer–provider chat belongs to a booking, so it is not removed as
 * an old pre-booking chat.</p>
 *
 * <p>Switch off with {@code booking.conversation-sync.enabled=false} (the immediate try still runs).</p>
 */
@Component
public class BookingConversationSyncJob {

    private static final Logger log = LoggerFactory.getLogger(BookingConversationSyncJob.class);

    static final String LINK_FIELD = "conversationLinkPending";
    static final String COMPLETION_FIELD = "conversationCompletionPending";
    static final String ATTEMPTS_FIELD = "conversationSyncAttempts";
    static final String NEXT_ATTEMPT_FIELD = "conversationSyncNextAttemptAt";
    public static final int BATCH_SIZE = 50;
    static final Duration FIRST_RETRY_DELAY = Duration.ofMinutes(1);
    static final Duration MAX_RETRY_DELAY = Duration.ofHours(6);
    static final int ATTENTION_AFTER_ATTEMPTS = 10;

    /** Outcome of one hand-over attempt. */
    public enum Outcome { DONE, NOTHING_TO_DO, FAILED, WAITING }

    /** Result of one scheduled run. {@code waiting}: due hand-overs left because messaging is not available. */
    public record Result(int done, int failed, int waiting) {
    }

    private final MongoTemplate mongoTemplate;
    private final ObjectProvider<BookingConversationLinkService> linkService;
    private final Clock clock;
    private final boolean enabled;
    private boolean unavailableLogged;

    @Autowired
    public BookingConversationSyncJob(MongoTemplate mongoTemplate,
                                      ObjectProvider<BookingConversationLinkService> linkService,
                                      @Value("${booking.conversation-sync.enabled:true}") boolean enabled) {
        this(mongoTemplate, linkService, Clock.systemUTC(), enabled);
    }

    BookingConversationSyncJob(MongoTemplate mongoTemplate, ObjectProvider<BookingConversationLinkService> linkService,
                               Clock clock, boolean enabled) {
        this.mongoTemplate = mongoTemplate;
        this.linkService = linkService;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${booking.conversation-sync.interval:PT1M}",
            initialDelayString = "${booking.conversation-sync.initial-delay:PT1M}")
    public void scheduledRun() {
        if (!enabled) {
            return;
        }
        try {
            Result result = run();
            if (result.done() + result.failed() > 0) {
                log.info("event=BOOKING_CONVERSATION_SYNC_RUN done={} failed={}", result.done(), result.failed());
            }
        } catch (RuntimeException e) {
            log.error("event=BOOKING_CONVERSATION_SYNC_RUN_FAILED cause={}", e.getClass().getSimpleName(), e);
        }
    }

    /** Retries the due hand-overs (oldest first, at most {@value #BATCH_SIZE}). */
    public Result run() {
        Instant now = Instant.now(clock);
        List<Booking> due = mongoTemplate.find(dueQuery(now), Booking.class);
        int done = 0;
        int failed = 0;
        int waiting = 0;
        for (Booking booking : due) {
            switch (attempt(booking, now)) {
                case DONE -> done++;
                case FAILED -> failed++;
                case WAITING -> waiting++;
                default -> { }
            }
            if (waiting > 0) {
                // Messaging is not available at all: the rest wait for the next run.
                waiting = due.size() - done - failed;
                break;
            }
        }
        return new Result(done, failed, waiting);
    }

    /**
     * Immediate try right after the booking was committed. Never throws: anything left over stays saved on the
     * booking and is retried by the scheduled run.
     */
    public Outcome syncNow(String bookingId) {
        if (bookingId == null || bookingId.isBlank()) {
            return Outcome.NOTHING_TO_DO;
        }
        Instant now = Instant.now(clock);
        Booking booking;
        try {
            booking = mongoTemplate.findById(bookingId, Booking.class);
        } catch (RuntimeException e) {
            log.warn("event=BOOKING_CONVERSATION_SYNC_LOAD_FAILED bookingId={} cause={}", bookingId,
                    e.getClass().getSimpleName());
            return Outcome.FAILED;
        }
        if (booking == null || !booking.hasConversationSyncPending()) {
            return Outcome.NOTHING_TO_DO;
        }
        return attempt(booking, now);
    }

    private Outcome attempt(Booking booking, Instant now) {
        BookingConversationLinkService links;
        try {
            links = linkService.getIfAvailable();
        } catch (RuntimeException e) {
            // Resolving the messaging service failed: counted and retried like any other failure.
            retryLater(booking, now, e);
            return Outcome.FAILED;
        }
        if (links == null) {
            if (!unavailableLogged) {
                log.warn("event=BOOKING_CONVERSATION_SYNC_WAITING reason=MESSAGING_NOT_AVAILABLE bookingId={}",
                        booking.getId());
                unavailableLogged = true;
            }
            return Outcome.WAITING;
        }
        unavailableLogged = false;

        try {
            if (Boolean.TRUE.equals(booking.getConversationLinkPending())) {
                links.linkBookingToConversation(booking.getId(), booking.getSeriesId(), booking.getListingId(),
                        booking.getCustomerId(), booking.getProviderId());
                clear(booking.getId(), LINK_FIELD);
            }
            if (Boolean.TRUE.equals(booking.getConversationCompletionPending())) {
                Instant completedAt = booking.getConversationCompletedAt() != null
                        ? booking.getConversationCompletedAt() : now;
                links.recordBookingCompleted(booking.getId(), completedAt);
                clear(booking.getId(), COMPLETION_FIELD);
            }
            finish(booking.getId());
            log.info("event=BOOKING_CONVERSATION_SYNC_DONE bookingId={}", booking.getId());
            return Outcome.DONE;
        } catch (RuntimeException e) {
            retryLater(booking, now, e);
            return Outcome.FAILED;
        }
    }

    /**
     * Due hand-overs: something still pending and the next attempt not in the future, the longest waiting first.
     * Index {@code (conversationSyncNextAttemptAt, _id)} (sparse: only bookings with a hand-over have the field).
     */
    static Query dueQuery(Instant now) {
        return new Query(new Criteria().andOperator(
                Criteria.where(NEXT_ATTEMPT_FIELD).lte(now),
                new Criteria().orOperator(Criteria.where(LINK_FIELD).is(true),
                        Criteria.where(COMPLETION_FIELD).is(true))))
                .with(Sort.by(Sort.Order.asc(NEXT_ATTEMPT_FIELD), Sort.Order.asc("id")))
                .limit(BATCH_SIZE);
    }

    /** Back-off after {@code attempts} failed attempts: 1 min × 2^(attempts-1), at most 6 h. */
    static Duration retryDelay(int attempts) {
        int doublings = Math.max(0, Math.min(attempts - 1, 20));
        Duration delay = FIRST_RETRY_DELAY.multipliedBy(1L << doublings);
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    /** One hand-over accepted by WP06: clears its flag only if it is still set. */
    private void clear(String bookingId, String field) {
        mongoTemplate.updateFirst(new Query(Criteria.where("id").is(bookingId).and(field).is(true)),
                new Update().unset(field), Booking.class);
    }

    /** Nothing left: removes the retry state (only when both flags are gone). */
    private void finish(String bookingId) {
        mongoTemplate.updateFirst(new Query(Criteria.where("id").is(bookingId)
                        .and(LINK_FIELD).ne(true).and(COMPLETION_FIELD).ne(true)),
                new Update().unset(ATTEMPTS_FIELD).unset(NEXT_ATTEMPT_FIELD), Booking.class);
    }

    /** Counts the failed attempt and moves the next one into the future (only while something is still pending). */
    private void retryLater(Booking booking, Instant now, RuntimeException cause) {
        int attempts = (booking.getConversationSyncAttempts() == null ? 0 : booking.getConversationSyncAttempts()) + 1;
        Instant next = now.plus(retryDelay(attempts));
        if (attempts >= ATTENTION_AFTER_ATTEMPTS) {
            log.error("event=BOOKING_CONVERSATION_SYNC_NEEDS_ATTENTION bookingId={} attempts={} cause={}",
                    booking.getId(), attempts, cause.getClass().getSimpleName());
        } else {
            log.warn("event=BOOKING_CONVERSATION_SYNC_RETRY_LATER bookingId={} attempts={} nextAttemptAt={} cause={}",
                    booking.getId(), attempts, next, cause.getClass().getSimpleName());
        }
        try {
            Query query = new Query(new Criteria().andOperator(
                    Criteria.where("id").is(booking.getId()),
                    new Criteria().orOperator(Criteria.where(LINK_FIELD).is(true),
                            Criteria.where(COMPLETION_FIELD).is(true))));
            mongoTemplate.updateFirst(query,
                    new Update().set(ATTEMPTS_FIELD, attempts).set(NEXT_ATTEMPT_FIELD, next), Booking.class);
        } catch (RuntimeException e) {
            // The database is failing too: the hand-over stays due and is tried again next run.
            log.warn("event=BOOKING_CONVERSATION_SYNC_RETRY_NOT_SAVED bookingId={} cause={}", booking.getId(),
                    e.getClass().getSimpleName());
        }
    }
}
