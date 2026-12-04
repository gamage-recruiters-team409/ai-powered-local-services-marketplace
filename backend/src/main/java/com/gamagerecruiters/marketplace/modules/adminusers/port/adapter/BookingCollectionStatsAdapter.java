package com.gamagerecruiters.marketplace.modules.adminusers.port.adapter;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.adminusers.port.UserBookingStatsPort;
import com.gamagerecruiters.marketplace.modules.adminusers.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * {@link UserBookingStatsPort} backed by the {@code bookings} collection. Read-only: aggregates booking totals,
 * monthly counts, outcome breakdowns, cancellation stats and upcoming/queued bookings for one customer or provider.
 */
@Component
@Primary
public class BookingCollectionStatsAdapter implements UserBookingStatsPort {

    private static final DateTimeFormatter MONTH_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM").withZone(ZoneOffset.UTC);

    private final MongoTemplate mongoTemplate;
    private final UserDirectoryPort userDirectory;
    private final Clock clock;

    @Autowired
    public BookingCollectionStatsAdapter(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory) {
        this(mongoTemplate, userDirectory, Clock.systemUTC());
    }

    public BookingCollectionStatsAdapter(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory, Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.userDirectory = userDirectory;
        this.clock = clock;
    }

    @Override
    public Optional<BookingTotals> totals(String userId, Role role) {
        Criteria party = partyCriteria(userId, role);
        long total = mongoTemplate.count(Query.query(party), Booking.class);
        long completed = countStatuses(party, BookingStatus.COMPLETED);
        long cancelled = countStatuses(party, BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.CANCELLED_BY_PROVIDER);
        long disputed = countStatuses(party, BookingStatus.DISPUTED);
        return Optional.of(new BookingTotals(total, completed, cancelled, disputed));
    }

    @Override
    public Optional<List<MonthCount>> bookingsPerMonth(String userId, Role role, List<Instant> monthStarts) {
        if (monthStarts == null || monthStarts.isEmpty()) {
            return Optional.of(List.of());
        }
        Instant earliest = monthStarts.get(0);
        Instant lastStart = monthStarts.get(monthStarts.size() - 1);
        Instant exclusiveEnd = nextMonthStart(lastStart);

        Query query = Query.query(new Criteria().andOperator(
                partyCriteria(userId, role),
                Criteria.where("createdAt").gte(earliest).lt(exclusiveEnd)));
        query.fields().include("createdAt");
        List<Booking> bookings = mongoTemplate.find(query, Booking.class);

        Map<String, Long> byMonth = new HashMap<>();
        for (Booking b : bookings) {
            if (b.getCreatedAt() != null) {
                byMonth.merge(MONTH_FMT.format(b.getCreatedAt()), 1L, Long::sum);
            }
        }

        List<MonthCount> result = new ArrayList<>(monthStarts.size());
        for (Instant start : monthStarts) {
            String key = MONTH_FMT.format(start);
            result.add(new MonthCount(key, start, byMonth.getOrDefault(key, 0L)));
        }
        return Optional.of(result);
    }

    @Override
    public Optional<BookingOutcomes> outcomes(String userId, Role role) {
        Criteria party = partyCriteria(userId, role);
        long completed = countStatuses(party, BookingStatus.COMPLETED);
        long cancelledByCustomer = countStatuses(party, BookingStatus.CANCELLED_BY_CUSTOMER);
        long cancelledByProvider = countStatuses(party, BookingStatus.CANCELLED_BY_PROVIDER);
        long disputed = countStatuses(party, BookingStatus.DISPUTED);
        long otherClosed = countStatuses(party,
                BookingStatus.DECLINED, BookingStatus.EXPIRED,
                BookingStatus.REFUNDED, BookingStatus.PARTIALLY_REFUNDED);
        return Optional.of(new BookingOutcomes(completed, cancelledByCustomer, cancelledByProvider, disputed, otherClosed));
    }

    @Override
    public Optional<Cancellations> cancellations(String userId, Role role) {
        Criteria party = partyCriteria(userId, role);
        long total = countStatuses(party, BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.CANCELLED_BY_PROVIDER);
        Instant thirtyDaysAgo = clock.instant().minus(Duration.ofDays(30));
        long last30Days = mongoTemplate.count(Query.query(new Criteria().andOperator(
                party,
                Criteria.where("status").in(BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.CANCELLED_BY_PROVIDER),
                Criteria.where("updatedAt").gte(thirtyDaysAgo))), Booking.class);
        long cancelledByThisUser = switch (role) {
            case CUSTOMER -> countStatuses(party, BookingStatus.CANCELLED_BY_CUSTOMER);
            case PROVIDER -> countStatuses(party, BookingStatus.CANCELLED_BY_PROVIDER);
            default -> 0L;
        };
        return Optional.of(new Cancellations(total, last30Days, cancelledByThisUser));
    }

    @Override
    public Optional<List<QueuedBooking>> queued(String userId, Role role, int limit) {
        Query query = Query.query(new Criteria().andOperator(
                partyCriteria(userId, role),
                Criteria.where("status").in(BookingStatus.OPEN_STATUSES)))
                .with(Sort.by(Sort.Order.asc("slotStart"), Sort.Order.asc("_id")))
                .limit(limit);
        query.fields().include("customerId", "providerId", "status", "slotStart", "priceSnapshot");

        List<Booking> bookings = mongoTemplate.find(query, Booking.class);
        Map<String, String> names = new HashMap<>();
        List<QueuedBooking> result = new ArrayList<>(bookings.size());
        for (Booking b : bookings) {
            String counterpartyId = role == Role.PROVIDER ? b.getCustomerId() : b.getProviderId();
            String counterpartyName = counterpartyId == null ? null : names.computeIfAbsent(counterpartyId, id ->
                    userDirectory.findById(id).map(UserDirectoryPort.UserAccount::displayName).orElse(null));
            BookingPriceSnapshot snap = b.getPriceSnapshot();
            String serviceTitle = snap == null ? null : snap.serviceTitle();
            BigDecimal amount = snap == null ? null : snap.totalPrice();
            String currency = snap == null ? null : snap.currency();
            result.add(new QueuedBooking(
                    b.getId(),
                    serviceTitle,
                    b.getStatus() == null ? null : b.getStatus().name(),
                    b.getSlotStart(),
                    counterpartyId,
                    counterpartyName,
                    amount,
                    currency));
        }
        return Optional.of(result);
    }

    private long countStatuses(Criteria party, BookingStatus... statuses) {
        return mongoTemplate.count(Query.query(new Criteria().andOperator(
                party,
                Criteria.where("status").in((Object[]) statuses))), Booking.class);
    }

    private static Criteria partyCriteria(String userId, Role role) {
        if (role == Role.PROVIDER) {
            return Criteria.where("providerId").is(userId);
        }
        if (role == Role.CUSTOMER) {
            return Criteria.where("customerId").is(userId);
        }
        return new Criteria().orOperator(
                Criteria.where("customerId").is(userId),
                Criteria.where("providerId").is(userId));
    }

    private static Instant nextMonthStart(Instant monthStart) {
        return LocalDate.ofInstant(monthStart, ZoneOffset.UTC)
                .plusMonths(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant();
    }
}
