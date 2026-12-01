package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingSummary;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionNotifier;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

/**
 * WP08 reminders (agreed with WP10, Danaja), sent through NotificationService, each at most once per booking, type
 * and recipient ({@link ReminderClaims}):
 * <ul>
 *   <li>COMPLETION_CONFIRM_REMINDER – customer, 42 h after "marked completed" (6 h before the 48 h auto-confirm),
 *       while still not confirmed and no issue raised.</li>
 *   <li>PROVIDER_COMPLETE_REMINDER – provider, when the booking is still IN_PROGRESS 3 h after its slot ended.</li>
 *   <li>BOOKING_NOT_STARTED_REMINDER – customer and provider, when the booking is still CONFIRMED 24 h after its
 *       slot ended (slots that ended in the last 7 days).</li>
 *   <li>REVIEW_INVITATION – customer, 1 h after completion was confirmed, when no review exists (within the 7-day
 *       review window).</li>
 * </ul>
 * Completion-based candidates come from WP08's own collection in bounded time windows, page by page, so every
 * due booking is reached. Booking data comes only through WP05's facades. One failing booking never stops the run.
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
    /** BookingStatsFacade.findOverdueBookings maximum. */
    static final int OVERDUE_LIMIT = 200;

    private final MongoTemplate mongoTemplate;
    private final BookingFacade bookingFacade;
    private final BookingStatsFacade bookingStats;
    private final ReviewRepository reviewRepository;
    private final ReminderClaims claims;
    private final CompletionNotifier notifier;

    public CompletionReminderService(MongoTemplate mongoTemplate, BookingFacade bookingFacade,
                                     BookingStatsFacade bookingStats, ReviewRepository reviewRepository,
                                     ReminderClaims claims, CompletionNotifier notifier) {
        this.mongoTemplate = mongoTemplate;
        this.bookingFacade = bookingFacade;
        this.bookingStats = bookingStats;
        this.reviewRepository = reviewRepository;
        this.claims = claims;
        this.notifier = notifier;
    }

    /** Number of reminders sent by one run, per type. */
    public record ReminderRun(int confirm, int providerComplete, int notStarted, int reviewInvitation) {
        public int total() {
            return confirm + providerComplete + notStarted + reviewInvitation;
        }
    }

    public ReminderRun runOnce(Instant now) {
        ReminderRun run = new ReminderRun(
                safely("confirm", () -> confirmReminders(now)),
                safely("provider-complete", () -> providerCompleteReminders(now)),
                safely("not-started", () -> notStartedReminders(now)),
                safely("review-invitation", () -> reviewInvitations(now)));
        if (run.total() > 0) {
            log.info("event=COMPLETION_REMINDERS_SENT confirm={} providerComplete={} notStarted={} reviewInvitation={}",
                    run.confirm(), run.providerComplete(), run.notStarted(), run.reviewInvitation());
        }
        return run;
    }

    int confirmReminders(Instant now) {
        Criteria due = Criteria.where("markedCompletedAt").gt(now.minus(CONFIRMATION_WINDOW))
                .lte(now.minus(CONFIRM_REMINDER_AFTER))
                .and("confirmedAt").is(null)
                .and("issueRaisedAt").is(null);
        int[] sent = {0};
        forEachCompletion(due, "markedCompletedAt", completion -> {
            BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
            if (booking.status() == BookingStatus.COMPLETION_PENDING
                    && send(NotificationType.COMPLETION_CONFIRM_REMINDER, booking.customerId(), booking, now)) {
                sent[0]++;
            }
        });
        return sent[0];
    }

    int providerCompleteReminders(Instant now) {
        Criteria started = Criteria.where("startedAt").gte(now.minus(LOOKBACK))
                .and("markedCompletedAt").is(null)
                .and("issueRaisedAt").is(null);
        int[] sent = {0};
        forEachCompletion(started, "startedAt", completion -> {
            BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
            boolean due = booking.status() == BookingStatus.IN_PROGRESS
                    && booking.slotEnd() != null
                    && !booking.slotEnd().plus(PROVIDER_COMPLETE_AFTER_SLOT_END).isAfter(now);
            if (due && send(NotificationType.PROVIDER_COMPLETE_REMINDER, booking.providerId(), booking, now)) {
                sent[0]++;
            }
        });
        return sent[0];
    }

    /**
     * Uses WP05's read-only {@code findOverdueBookings} (CONFIRMED or IN_PROGRESS, slot ended, oldest first, max 200).
     * Known limit: if more than 200 older overdue bookings exist, newer ones are not reached in that run; a windowed
     * query in BookingStatsFacade (slot ended after a given time) is requested from WP05 to remove this.
     */
    int notStartedReminders(Instant now) {
        Instant endedBefore = now.minus(NOT_STARTED_AFTER_SLOT_END);
        Instant endedAfter = now.minus(LOOKBACK);
        List<BookingSummary> overdue = bookingStats.findOverdueBookings(OVERDUE_LIMIT);
        int sent = 0;
        for (BookingSummary booking : overdue) {
            if (booking.status() != BookingStatus.CONFIRMED || booking.slotEnd() == null
                    || booking.slotEnd().isAfter(endedBefore) || booking.slotEnd().isBefore(endedAfter)) {
                continue;
            }
            try {
                for (String recipient : List.of(booking.customerId(), booking.providerId())) {
                    if (claims.claim(NotificationType.BOOKING_NOT_STARTED_REMINDER, booking.bookingId(), recipient, now)) {
                        notifier.reminder(NotificationType.BOOKING_NOT_STARTED_REMINDER, recipient, booking.bookingId(),
                                booking.status(), booking.slotStart());
                        sent++;
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("event=COMPLETION_REMINDER_FAILED type=BOOKING_NOT_STARTED_REMINDER bookingId={} cause={}",
                        booking.bookingId(), ex.getClass().getSimpleName());
            }
        }
        return sent;
    }

    int reviewInvitations(Instant now) {
        Criteria confirmed = Criteria.where("confirmedAt").gte(now.minus(LOOKBACK))
                .lte(now.minus(REVIEW_INVITATION_AFTER));
        int[] sent = {0};
        forEachCompletion(confirmed, "confirmedAt", completion -> {
            if (reviewRepository.existsByBookingId(completion.getBookingId())) {
                return;
            }
            BookingParticipants booking = bookingFacade.getBookingParticipants(completion.getBookingId());
            if (booking.status() == BookingStatus.COMPLETED
                    && send(NotificationType.REVIEW_INVITATION, booking.customerId(), booking, now)) {
                sent[0]++;
            }
        });
        return sent[0];
    }

    private boolean send(NotificationType type, String recipientId, BookingParticipants booking, Instant now) {
        if (!claims.claim(type, booking.bookingId(), recipientId, now)) {
            return false;
        }
        notifier.reminder(type, recipientId, booking.bookingId(), booking.status(), booking.slotStart());
        return true;
    }

    /** Pages through the matching completions (oldest first, bounded); one failing booking is logged and skipped. */
    private void forEachCompletion(Criteria criteria, String sortField, Consumer<ServiceCompletion> action) {
        for (int page = 0; page < MAX_PAGES; page++) {
            Query query = new Query(criteria)
                    .with(Sort.by(Sort.Order.asc(sortField), Sort.Order.asc("_id")))
                    .skip((long) page * PAGE_SIZE)
                    .limit(PAGE_SIZE);
            List<ServiceCompletion> completions = mongoTemplate.find(query, ServiceCompletion.class);
            for (ServiceCompletion completion : completions) {
                try {
                    action.accept(completion);
                } catch (RuntimeException ex) {
                    log.warn("event=COMPLETION_REMINDER_FAILED bookingId={} cause={}",
                            completion.getBookingId(), ex.getClass().getSimpleName());
                }
            }
            if (completions.size() < PAGE_SIZE) {
                return;
            }
        }
    }

    private static int safely(String name, java.util.function.IntSupplier step) {
        try {
            return step.getAsInt();
        } catch (RuntimeException ex) {
            log.warn("event=COMPLETION_REMINDER_STEP_FAILED step={} cause={}", name, ex.getClass().getSimpleName());
            return 0;
        }
    }
}
