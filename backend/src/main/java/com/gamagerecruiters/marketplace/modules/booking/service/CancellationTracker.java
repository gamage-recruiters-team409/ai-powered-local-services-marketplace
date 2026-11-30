package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;

/**
 * Counts a user's cancellations for the repeated-cancellation rules ("Track Cancellations", UC-06).
 * The counting rule (TL-approved): a customer's cancellations AND free withdrawals count; a provider's count only
 * when a confirmed (paid) booking was cancelled – a provider cancelling before payment (C-01) is free.
 * Read from the booking timeline, so nothing extra is stored and the WP09 statistics use the same rule.
 */
@Component
public class CancellationTracker {

    /** Provider cancellations from these statuses count (the paid ones). */
    private static final Set<BookingStatus> COUNTED_PROVIDER_FROM = EnumSet.of(BookingStatus.CONFIRMED,
            BookingStatus.IN_PROGRESS);

    private final MongoTemplate mongoTemplate;
    private final CancellationPolicy policy;

    public CancellationTracker(MongoTemplate mongoTemplate, CancellationPolicy policy) {
        this.mongoTemplate = mongoTemplate;
        this.policy = policy;
    }

    /**
     * One cancellation action = one count: the visits of a recurring booking cancelled together share the same
     * series and time, so they count once (agreed decision A). Every single booking is its own key.
     */
    public static String actionKey(Booking booking, BookingStatusChange change) {
        String owner = booking.getSeriesId() != null ? "series:" + booking.getSeriesId() : "booking:" + booking.getId();
        return owner + "@" + change.getChangedAt();
    }

    /** True when this status change counts against the party who cancelled. */
    public static boolean counts(BookingStatusChange change) {
        if (change.getToStatus() == BookingStatus.CANCELLED_BY_CUSTOMER) {
            return true;
        }
        return change.getToStatus() == BookingStatus.CANCELLED_BY_PROVIDER
                && COUNTED_PROVIDER_FROM.contains(change.getFromStatus());
    }

    /** Whether a cancellation by {@code party} from {@code fromStatus} would count. */
    public static boolean wouldCount(BookingParty party, BookingStatus fromStatus) {
        return party == BookingParty.CUSTOMER || COUNTED_PROVIDER_FROM.contains(fromStatus);
    }

    /** Counted cancellations by this user (as {@code party}) in the last window-days. */
    public long count(String userId, BookingParty party, Instant now) {
        return cancellationTimes(userId, party, now.minus(policy.window())).size();
    }

    /**
     * End of a customer's restriction (UC-05 E5): when review-threshold counted cancellations fell within one
     * window, the customer is limited for restriction-days after the cancellation that reached it.
     */
    public Optional<Instant> customerRestrictedUntil(String customerId, Instant now) {
        Instant lookBack = now.minus(policy.window()).minus(policy.restriction());
        return restrictedUntil(cancellationTimes(customerId, BookingParty.CUSTOMER, lookBack), policy, now);
    }

    /** Pure rule, separated for unit tests; {@code times} sorted oldest first. */
    static Optional<Instant> restrictedUntil(List<Instant> times, CancellationPolicy policy, Instant now) {
        int needed = policy.reviewThreshold();
        Instant until = null;
        for (int i = needed - 1; i < times.size(); i++) {
            Instant reached = times.get(i);
            Instant firstOfRun = times.get(i - needed + 1);
            if (!firstOfRun.isBefore(reached.minus(policy.window()))) {
                Instant end = reached.plus(policy.restriction());
                if (end.isAfter(now) && (until == null || end.isAfter(until))) {
                    until = end;
                }
            }
        }
        return Optional.ofNullable(until);
    }

    /** Times of this user's counted cancellations since {@code since}, oldest first. */
    List<Instant> cancellationTimes(String userId, BookingParty party, Instant since) {
        BookingStatus cancelled = party == BookingParty.CUSTOMER ? BookingStatus.CANCELLED_BY_CUSTOMER
                : BookingStatus.CANCELLED_BY_PROVIDER;
        String userField = party == BookingParty.CUSTOMER ? "customerId" : "providerId";
        // A cancelled booking is final, so its status is the cancelled status (index-backed by userField first).
        Query query = new Query(Criteria.where(userField).is(userId).and("status").is(cancelled)
                .and("timeline").elemMatch(Criteria.where("toStatus").is(cancelled).and("changedAt").gte(since)));
        query.fields().include("timeline").include("seriesId");

        List<Instant> times = new ArrayList<>();
        Set<String> actions = new HashSet<>();
        for (Booking booking : mongoTemplate.find(query, Booking.class)) {
            for (BookingStatusChange change : booking.getTimeline()) {
                if (change.getToStatus() == cancelled && change.getChangedAt() != null
                        && !change.getChangedAt().isBefore(since) && counts(change)
                        && actions.add(actionKey(booking, change))) {
                    times.add(change.getChangedAt());
                }
            }
        }
        times.sort(null);
        return times;
    }
}
