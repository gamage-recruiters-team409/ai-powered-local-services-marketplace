package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingSummary;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionNotifier;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationDelivery;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

/**
 * WP08 reminders (agreed with WP06, Danaja), each delivered at most once per booking, type and recipient:
 * <ul>
 *   <li>COMPLETION_CONFIRM_REMINDER – customer, 42 h after "marked completed" (6 h before the 48 h auto-confirm),
 *       while still not confirmed and no issue raised.</li>
 *   <li>PROVIDER_COMPLETE_REMINDER – provider, when the booking is still IN_PROGRESS 3 h after its slot ended.</li>
 *   <li>BOOKING_NOT_STARTED_REMINDER – customer and provider, when the booking is still CONFIRMED 24 h after its
 *       slot ended (slots that ended in the last 7 days).</li>
 *   <li>REVIEW_INVITATION – customer, 1 h after completion was confirmed, when no review exists (within the 7-day
 *       review window).</li>
 * </ul>
 * <b>Delivery (TL review F1)</b>: {@link ReminderClaims} + WP06 {@code deliverOnce} with the claim ID as delivery
 * key. A failed or interrupted delivery stays PENDING and is retried; only a confirmed delivery counts as sent.
 * <p>
 * <b>Forward progress (TL review F2)</b>: every step is bounded ({@link #MAX_PAGES} x {@link #PAGE_SIZE} per run)
 * and continues where the previous run stopped ({@link ReminderCursors}), starting again from the beginning once the
 * end is reached. Completion-based steps also mark a completion as done once its reminder is finished or no longer
 * needed, so it leaves the candidate query. The not-started step reads only CONFIRMED bookings in its time window
 * through WP05's filtered, paged {@code findBookingsBySlotEnd}. One failing booking never stops the run.
 */
@Component
public class CompletionReminderService {

    private static final Logger log = LoggerFactory.getLogger(CompletionReminderService.class);

    static final Duration CONFIRM_REMINDER_AFTER = Duration.ofHours(42);
    static final Duration CONFIRMATION_WINDOW = Duration.ofHours(48);
    static final Duration PROVIDER_COMPLETE_AFTER_SLOT_END = Duration.ofHours(3);
    static final Duration NOT_STARTED_AFTER_SLOT_END = Duration.ofHours(24);
    static final Duration REVIEW_INVITATION_AFTER = Duration.ofHours(1);
    static final Duration LOOKBACK = Duration.ofDays(7);

    static final int PAGE_SIZE = 200;
    static final int MAX_PAGES = 10;

    static final String CONFIRM = "confirm";
    static final String PROVIDER_COMPLETE = "provider-complete";
    static final String NOT_STARTED = "not-started";
    static final String REVIEW_INVITATION = "review-invitation";

    private final MongoTemplate mongoTemplate;
    private final BookingFacade bookingFacade;
    private final BookingStatsFacade bookingStats;
    private final ReviewRepository reviewRepository;
    private final ReminderClaims claims;
    private final ReminderCursors cursors;
    private final CompletionNotifier notifier;
    private final int pageSize;
    private final int maxPages;

    @org.springframework.beans.factory.annotation.Autowired
    public CompletionReminderService(MongoTemplate mongoTemplate, BookingFacade bookingFacade,
                                     BookingStatsFacade bookingStats, ReviewRepository reviewRepository,
                                     ReminderClaims claims, ReminderCursors cursors, CompletionNotifier notifier) {
        this(mongoTemplate, bookingFacade, bookingStats, reviewRepository, claims, cursors, notifier,
                PAGE_SIZE, MAX_PAGES);
    }

    /** Smaller bounds for tests (more candidates than one run may process). */
    CompletionReminderService(MongoTemplate mongoTemplate, BookingFacade bookingFacade,
                              BookingStatsFacade bookingStats, ReviewRepository reviewRepository,
                              ReminderClaims claims, ReminderCursors cursors, CompletionNotifier notifier,
                              int pageSize, int maxPages) {
        this.mongoTemplate = mongoTemplate;
        this.bookingFacade = bookingFacade;
        this.bookingStats = bookingStats;
        this.reviewRepository = reviewRepository;
        this.claims = claims;
        this.cursors = cursors;
        this.notifier = notifier;
        this.pageSize = pageSize;
        this.maxPages = maxPages;
    }

    /** Number of reminders actually delivered (saved by WP06) by one run, per type. */
    public record ReminderRun(int confirm, int providerComplete, int notStarted, int reviewInvitation) {
        public int total() {
            return confirm + providerComplete + notStarted + reviewInvitation;
        }
    }

    public ReminderRun runOnce(Instant now) {
        ReminderRun run = new ReminderRun(
                safely(CONFIRM, () -> confirmReminders(now)),
                safely(PROVIDER_COMPLETE, () -> providerCompleteReminders(now)),
                safely(NOT_STARTED, () -> notStartedReminders(now)),
                safely(REVIEW_INVITATION, () -> reviewInvitations(now)));
        if (run.total() > 0) {
            log.info("event=COMPLETION_REMINDERS_SENT confirm={} providerComplete={} notStarted={} reviewInvitation={}",
                    run.confirm(), run.providerComplete(), run.notStarted(), run.reviewInvitation());
        }
        return run;
    }

    // ------------------------------------------------------------------ steps

    int confirmReminders(Instant now) {
        Criteria due = Criteria.where("markedCompletedAt").gt(now.minus(CONFIRMATION_WINDOW))
                .lte(now.minus(CONFIRM_REMINDER_AFTER))
                .and("confirmedAt").is(null)
                .and("issueRaisedAt").is(null)
                .and("confirmReminderDoneAt").is(null);
        return forEachCompletion(CONFIRM, due, "markedCompletedAt", ServiceCompletion::getMarkedCompletedAt,
                "confirmReminderDoneAt", now, completion -> {
                    BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
                    if (booking.status() != BookingStatus.COMPLETION_PENDING) {
                        return Step.NOT_NEEDED; // confirmed, disputed or auto-confirmed meanwhile
                    }
                    return deliver(NotificationType.COMPLETION_CONFIRM_REMINDER, booking.customerId(),
                            booking.bookingId(), booking.status(), booking.slotStart(), now);
                });
    }

    int providerCompleteReminders(Instant now) {
        Criteria started = Criteria.where("startedAt").gte(now.minus(LOOKBACK))
                .and("markedCompletedAt").is(null)
                .and("issueRaisedAt").is(null)
                .and("providerCompleteReminderDoneAt").is(null);
        return forEachCompletion(PROVIDER_COMPLETE, started, "startedAt", ServiceCompletion::getStartedAt,
                "providerCompleteReminderDoneAt", now, completion -> {
                    BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
                    if (booking.status() != BookingStatus.IN_PROGRESS || booking.slotEnd() == null) {
                        return Step.NOT_NEEDED;
                    }
                    if (booking.slotEnd().plus(PROVIDER_COMPLETE_AFTER_SLOT_END).isAfter(now)) {
                        return Step.NOT_YET; // checked again by a later run
                    }
                    return deliver(NotificationType.PROVIDER_COMPLETE_REMINDER, booking.providerId(),
                            booking.bookingId(), booking.status(), booking.slotStart(), now);
                });
    }

    /**
     * CONFIRMED bookings whose slot ended between 7 days and 24 h ago, read page by page through WP05's filtered
     * {@code findBookingsBySlotEnd} (slotEnd, id order), continuing after the saved position.
     */
    int notStartedReminders(Instant now) {
        Instant endedAfter = now.minus(LOOKBACK);
        Instant endedBefore = now.minus(NOT_STARTED_AFTER_SLOT_END);
        ReminderCursor cursor = cursors.get(NOT_STARTED);
        Instant afterSlotEnd = cursor == null ? null : cursor.getLastValue();
        String afterId = cursor == null ? null : cursor.getLastId();
        int sent = 0;
        for (int page = 0; page < maxPages; page++) {
            List<BookingSummary> bookings = bookingStats.findBookingsBySlotEnd(BookingStatus.CONFIRMED,
                    endedAfter, endedBefore, afterSlotEnd, afterId, pageSize);
            for (BookingSummary booking : bookings) {
                for (String recipient : List.of(booking.customerId(), booking.providerId())) {
                    try {
                        if (deliver(NotificationType.BOOKING_NOT_STARTED_REMINDER, recipient, booking.bookingId(),
                                booking.status(), booking.slotStart(), now) == Step.DELIVERED) {
                            sent++;
                        }
                    } catch (RuntimeException ex) {
                        log.warn("event=COMPLETION_REMINDER_FAILED type=BOOKING_NOT_STARTED_REMINDER bookingId={} cause={}",
                                booking.bookingId(), ex.getClass().getSimpleName());
                    }
                }
            }
            if (bookings.size() < pageSize) {
                cursors.reset(NOT_STARTED, now);
                return sent;
            }
            BookingSummary last = bookings.get(bookings.size() - 1);
            afterSlotEnd = last.slotEnd();
            afterId = last.bookingId();
            cursors.save(NOT_STARTED, afterSlotEnd, afterId, now);
        }
        return sent;
    }

    int reviewInvitations(Instant now) {
        Criteria confirmed = Criteria.where("confirmedAt").gte(now.minus(LOOKBACK))
                .lte(now.minus(REVIEW_INVITATION_AFTER))
                .and("reviewInvitationDoneAt").is(null);
        return forEachCompletion(REVIEW_INVITATION, confirmed, "confirmedAt", ServiceCompletion::getConfirmedAt,
                "reviewInvitationDoneAt", now, completion -> {
                    if (reviewRepository.existsByBookingId(completion.getBookingId())) {
                        return Step.NOT_NEEDED;
                    }
                    BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
                    if (booking.status() != BookingStatus.COMPLETED) {
                        return Step.NOT_NEEDED;
                    }
                    return deliver(NotificationType.REVIEW_INVITATION, booking.customerId(), booking.bookingId(),
                            booking.status(), booking.slotStart(), now);
                });
    }

    // ------------------------------------------------------------------ delivery

    /** What happened to one candidate in this run. */
    enum Step {
        /** WP06 saved the reminder now (the only outcome that is counted). */
        DELIVERED,
        /** The reminder is finished (sent earlier, skipped or given up); the candidate is done. */
        FINISHED,
        /** Not needed any more (status changed, review written); the candidate is done. */
        NOT_NEEDED,
        /** Not due yet, held by another run, or waiting for a retry; checked again later. */
        NOT_YET
    }

    private Step deliver(NotificationType type, String recipientId, String bookingId, BookingStatus status,
                         Instant slotStart, Instant now) {
        ReminderClaims.Acquire attempt = claims.acquire(type, bookingId, recipientId, now);
        if (!attempt.acquired()) {
            return attempt.finished() ? Step.FINISHED : Step.NOT_YET;
        }
        ReminderClaim claim = attempt.claim();
        NotificationDelivery outcome = notifier.reminder(type, recipientId, bookingId, status, slotStart, claim.getId());
        ReminderClaimStatus result = claims.finish(claim, outcome, now);
        if (outcome == NotificationDelivery.DELIVERED && result != null) {
            return Step.DELIVERED;
        }
        return result != null && result.finished() ? Step.FINISHED : Step.NOT_YET;
    }

    /**
     * Bounded keyset paging over WP08's own completions (sortField, then id), continuing after the saved position
     * and starting again from the beginning once the end is reached. A candidate whose reminder is delivered,
     * finished or no longer needed is marked done ({@code doneField}) and leaves the query.
     *
     * @return reminders delivered in this run
     */
    private int forEachCompletion(String step, Criteria candidates, String sortField,
                                  Function<ServiceCompletion, Instant> sortValue, String doneField, Instant now,
                                  Function<ServiceCompletion, Step> action) {
        ReminderCursor cursor = cursors.get(step);
        Instant lastValue = cursor == null ? null : cursor.getLastValue();
        String lastId = cursor == null ? null : cursor.getLastId();
        int delivered = 0;
        for (int page = 0; page < maxPages; page++) {
            Criteria criteria = lastValue == null ? candidates : new Criteria().andOperator(candidates,
                    new Criteria().orOperator(
                            Criteria.where(sortField).gt(lastValue),
                            new Criteria().andOperator(Criteria.where(sortField).is(lastValue),
                                    Criteria.where("id").gt(lastId))));
            Query query = new Query(criteria)
                    .with(Sort.by(Sort.Order.asc(sortField), Sort.Order.asc("id")))
                    .limit(pageSize);
            List<ServiceCompletion> completions = mongoTemplate.find(query, ServiceCompletion.class);
            for (ServiceCompletion completion : completions) {
                try {
                    Step result = action.apply(completion);
                    if (result == Step.DELIVERED) {
                        delivered++;
                    }
                    if (result != Step.NOT_YET) {
                        markDone(completion.getId(), doneField, now);
                    }
                } catch (RuntimeException ex) {
                    log.warn("event=COMPLETION_REMINDER_FAILED step={} bookingId={} cause={}",
                            step, completion.getBookingId(), ex.getClass().getSimpleName());
                }
            }
            if (completions.size() < pageSize) {
                cursors.reset(step, now);
                return delivered;
            }
            ServiceCompletion last = completions.get(completions.size() - 1);
            lastValue = sortValue.apply(last);
            lastId = last.getId();
            cursors.save(step, lastValue, lastId, now);
        }
        return delivered;
    }

    private void markDone(String completionId, String doneField, Instant now) {
        mongoTemplate.updateFirst(new Query(Criteria.where("id").is(completionId).and(doneField).is(null)),
                new Update().set(doneField, now), ServiceCompletion.class);
    }

    private static int safely(String name, IntSupplier step) {
        try {
            return step.getAsInt();
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_REMINDER_STEP_FAILED step={} cause={}", name, ex.getClass().getSimpleName());
            return 0;
        }
    }
}
