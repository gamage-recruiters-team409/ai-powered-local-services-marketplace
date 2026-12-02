package com.gamagerecruiters.marketplace.modules.booking.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingSummary;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingUserStats;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.DailyCount;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.FulfillmentRates;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.LateStart;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.MonthlyCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.MonthlyCount;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.ProviderCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.PublicProviderMetrics;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.RepeatCancellation;

@Service
public class BookingStatsFacadeImpl implements BookingStatsFacade {

    static final Set<Role> STATS_ROLES = EnumSet.of(Role.ADMIN, Role.SUPER_ADMIN, Role.SUPPORT_ADMIN,
            Role.FINANCE_ADMIN, Role.MODERATOR);
    static final int MAX_OVERDUE_LIMIT = 200;
    static final int MAX_DAY_RANGE = 366;
    static final int NEXT_BOOKINGS = 5;
    static final int MONTHS = 6;
    static final int MAX_TOP_PROVIDERS = 50;
    static final String BOOKINGS_COLLECTION = "bookings";

    private static final Set<BookingStatus> CANCELLED = EnumSet.of(
            BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.CANCELLED_BY_PROVIDER);
    private static final Set<BookingStatus> OVERDUE_STATUSES = EnumSet.of(
            BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS);
    /** Upcoming bookings that can still happen. */
    private static final Set<BookingStatus> UPCOMING_STATUSES = EnumSet.of(
            BookingStatus.PENDING_PROVIDER, BookingStatus.AWAITING_PAYMENT, BookingStatus.CONFIRMED);

    private final MongoTemplate mongoTemplate;
    private final Clock clock;

    @Autowired
    public BookingStatsFacadeImpl(MongoTemplate mongoTemplate) {
        this(mongoTemplate, Clock.system(SlotServiceImpl.BUSINESS_ZONE));
    }

    BookingStatsFacadeImpl(MongoTemplate mongoTemplate, Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.clock = clock;
    }

    @Override
    public BookingUserStats getUserStats(String userId) {
        assertStatsAccess();
        if (userId == null || userId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "USER_ID_REQUIRED", "userId is required");
        }
        Criteria ofUser = new Criteria().orOperator(
                Criteria.where("customerId").is(userId), Criteria.where("providerId").is(userId));

        // Counted inside MongoDB (TL review): one $facet aggregation instead of loading every booking.
        // The $or match is index-backed: customerId_1_status_1 and providerId_1_slotStart_1 both start with the
        // matched field, so MongoDB answers each branch from an index.
        YearMonth thisMonth = YearMonth.now(clock.withZone(SlotServiceImpl.BUSINESS_ZONE));
        YearMonth firstMonth = thisMonth.minusMonths(MONTHS - 1L);
        Date monthsFrom = Date.from(firstMonth.atDay(1).atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant());

        Document totalsGroup = new Document("$group", new Document("_id", null)
                .append("total", new Document("$sum", 1))
                .append("completed", countWhen(new Document("$eq",
                        List.of("$status", BookingStatus.COMPLETED.name()))))
                .append("cancelled", countWhen(new Document("$in", List.of("$status",
                        CANCELLED.stream().map(Enum::name).toList()))))
                .append("disputed", countWhen(new Document("$in", List.of(BookingStatus.DISPUTED.name(),
                        new Document("$ifNull", List.of("$timeline.toStatus", List.of())))))));
        List<Document> monthsPipeline = List.of(
                new Document("$match", new Document("createdAt", new Document("$gte", monthsFrom))),
                new Document("$group", new Document("_id", new Document("$dateToString",
                        new Document("format", "%Y-%m").append("date", "$createdAt")
                                .append("timezone", SlotServiceImpl.BUSINESS_ZONE.getId())))
                        .append("count", new Document("$sum", 1))));
        Document facet = new Document("$facet", new Document("totals", List.of(totalsGroup))
                .append("months", monthsPipeline));

        Aggregation aggregation = Aggregation.newAggregation(Aggregation.match(ofUser), context -> facet);
        Document result = mongoTemplate.aggregate(aggregation, BOOKINGS_COLLECTION, Document.class)
                .getUniqueMappedResult();

        Document totals = firstOrEmpty(result, "totals");
        Map<YearMonth, Long> months = new LinkedHashMap<>();
        for (int i = MONTHS - 1; i >= 0; i--) {
            months.put(thisMonth.minusMonths(i), 0L);
        }
        if (result != null && result.getList("months", Document.class) != null) {
            for (Document m : result.getList("months", Document.class)) {
                YearMonth month = YearMonth.parse(m.getString("_id"));
                months.computeIfPresent(month, (k, v) -> v + number(m, "count"));
            }
        }

        Query next = new Query(new Criteria().andOperator(ofUser,
                Criteria.where("status").in(UPCOMING_STATUSES),
                Criteria.where("slotStart").gte(clock.instant())))
                .with(Sort.by(Sort.Direction.ASC, "slotStart"))
                .limit(NEXT_BOOKINGS);
        List<BookingSummary> nextBookings = mongoTemplate.find(next, Booking.class).stream()
                .map(BookingStatsFacadeImpl::toSummary).toList();

        List<MonthlyCount> lastSixMonths = months.entrySet().stream()
                .map(e -> new MonthlyCount(e.getKey(), e.getValue())).toList();
        return new BookingUserStats(userId, number(totals, "total"), number(totals, "completed"),
                number(totals, "cancelled"), number(totals, "disputed"), lastSixMonths, nextBookings);
    }

    private static Document countWhen(Document condition) {
        return new Document("$sum", new Document("$cond", List.of(condition, 1, 0)));
    }

    private static Document firstOrEmpty(Document result, String key) {
        if (result == null) {
            return new Document();
        }
        List<Document> list = result.getList(key, Document.class);
        return list == null || list.isEmpty() ? new Document() : list.get(0);
    }

    private static long number(Document document, String key) {
        Object value = document.get(key);
        return value instanceof Number n ? n.longValue() : 0L;
    }

    @Override
    public List<BookingSummary> findOverdueBookings(int limit) {
        return findOverdueBookings(limit, null);
    }

    @Override
    public List<BookingSummary> findOverdueBookings(int limit, String categoryId) {
        assertStatsAccess();
        assertLimit(limit);
        Criteria criteria = Criteria.where("status").in(OVERDUE_STATUSES).and("slotEnd").lt(clock.instant());
        withCategory(criteria, categoryId);
        Query query = new Query(criteria)
                .with(Sort.by(Sort.Order.asc("slotEnd"), Sort.Order.asc("id")))
                .limit(limit);
        return mongoTemplate.find(query, Booking.class).stream().map(BookingStatsFacadeImpl::toSummary).toList();
    }

    @Override
    public List<LateStart> findLateStarts(int limit, String categoryId) {
        assertStatsAccess();
        assertLimit(limit);
        Instant now = clock.instant();
        Criteria criteria = Criteria.where("status").is(BookingStatus.CONFIRMED).and("slotStart").lt(now);
        withCategory(criteria, categoryId);
        // Oldest start first = most late first; _id breaks ties so the list is stable.
        Query query = new Query(criteria)
                .with(Sort.by(Sort.Order.asc("slotStart"), Sort.Order.asc("id")))
                .limit(limit);
        return mongoTemplate.find(query, Booking.class).stream()
                .map(b -> new LateStart(b.getId(), b.getRef(), b.getListingId(),
                        b.getPriceSnapshot() == null ? null : b.getPriceSnapshot().serviceTitle(),
                        b.getPriceSnapshot() == null ? null : b.getPriceSnapshot().categoryId(),
                        b.getCustomerId(), b.getProviderId(), b.getSlotStart(),
                        Duration.between(b.getSlotStart(), now).toMinutes()))
                .toList();
    }

    private static void assertLimit(int limit) {
        if (limit < 1 || limit > MAX_OVERDUE_LIMIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LIMIT",
                    "limit must be between 1 and " + MAX_OVERDUE_LIMIT);
        }
    }

    private static void withCategory(Criteria criteria, String categoryId) {
        if (categoryId != null && !categoryId.isBlank()) {
            criteria.and("priceSnapshot.categoryId").is(categoryId.trim());
        }
    }

    @Override
    public List<RepeatCancellation> findRepeatCancellations(int minCount, int days) {
        assertStatsAccess();
        if (minCount < 1 || minCount > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MIN_COUNT", "minCount must be between 1 and 100");
        }
        if (days < 1 || days > 365) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DAYS", "days must be between 1 and 365");
        }
        Instant since = clock.instant().minus(Duration.ofDays(days));
        Query query = new Query(Criteria.where("status").in(CANCELLED)
                .and("timeline").elemMatch(Criteria.where("toStatus").in(CANCELLED).and("changedAt").gte(since)));
        query.fields().include("customerId", "providerId", "status", "timeline", "seriesId");

        Map<String, long[]> counts = new HashMap<>();
        Set<String> actions = new HashSet<>();
        Map<String, Instant> last = new HashMap<>();
        for (Booking b : mongoTemplate.find(query, Booking.class)) {
            for (BookingStatusChange c : b.getTimeline()) {
                // Same counting rule as the WP05 cancellation limits: a provider's free cancellation before
                // payment (C-01) does not count.
                if (!CANCELLED.contains(c.getToStatus()) || c.getChangedAt() == null
                        || c.getChangedAt().isBefore(since) || !CancellationTracker.counts(c)) {
                    continue;
                }
                boolean byCustomer = c.getToStatus() == BookingStatus.CANCELLED_BY_CUSTOMER;
                String key = (byCustomer ? "CUSTOMER|" + b.getCustomerId() : "PROVIDER|" + b.getProviderId());
                // A recurring booking cancelled in one action counts once (same rule as the cancellation limits).
                if (!actions.add(key + "|" + CancellationTracker.actionKey(b, c))) {
                    continue;
                }
                counts.computeIfAbsent(key, k -> new long[1])[0]++;
                last.merge(key, c.getChangedAt(), (a, x) -> a.isAfter(x) ? a : x);
            }
        }
        List<String> repeaters = counts.entrySet().stream()
                .filter(e -> e.getValue()[0] >= minCount).map(Map.Entry::getKey).toList();
        Map<String, Long> totals = totalBookingsInWindow(repeaters, since);

        List<RepeatCancellation> result = new ArrayList<>();
        for (String key : repeaters) {
            String[] parts = key.split("\\|", 2);
            long count = counts.get(key)[0];
            result.add(new RepeatCancellation(parts[1], parts[0], count,
                    Math.max(count, totals.getOrDefault(key, 0L)), last.get(key)));
        }
        result.sort(Comparator.comparingLong(RepeatCancellation::count).reversed()
                .thenComparing(RepeatCancellation::lastCancelledAt, Comparator.reverseOrder()));
        return result;
    }

    /**
     * For each "ROLE|userId" key: bookings that user had in that role during the window, i.e. created in the
     * window or cancelled in the window. Each counted cancellation is in this set, so the rate is never above 100%.
     */
    private Map<String, Long> totalBookingsInWindow(List<String> keys, Instant since) {
        Map<String, Long> totals = new HashMap<>();
        if (keys.isEmpty()) {
            return totals;
        }
        List<String> customers = new ArrayList<>();
        List<String> providers = new ArrayList<>();
        for (String key : keys) {
            String[] parts = key.split("\\|", 2);
            ("CUSTOMER".equals(parts[0]) ? customers : providers).add(parts[1]);
        }
        Criteria inWindow = new Criteria().orOperator(
                Criteria.where("createdAt").gte(since),
                Criteria.where("timeline").elemMatch(Criteria.where("toStatus").in(CANCELLED)
                        .and("changedAt").gte(since)));
        Criteria ofUsers = new Criteria().orOperator(
                Criteria.where("customerId").in(customers), Criteria.where("providerId").in(providers));
        Query query = new Query(new Criteria().andOperator(ofUsers, inWindow));
        query.fields().include("customerId", "providerId");
        for (Booking b : mongoTemplate.find(query, Booking.class)) {
            if (customers.contains(b.getCustomerId())) {
                totals.merge("CUSTOMER|" + b.getCustomerId(), 1L, Long::sum);
            }
            if (providers.contains(b.getProviderId())) {
                totals.merge("PROVIDER|" + b.getProviderId(), 1L, Long::sum);
            }
        }
        return totals;
    }

    @Override
    public Map<BookingStatus, Long> countByStatus() {
        assertStatsAccess();
        Map<BookingStatus, Long> result = new EnumMap<>(BookingStatus.class);
        for (BookingStatus s : BookingStatus.values()) {
            result.put(s, 0L);
        }
        Aggregation agg = Aggregation.newAggregation(Aggregation.group("status").count().as("count"));
        for (Document d : mongoTemplate.aggregate(agg, Booking.class, Document.class).getMappedResults()) {
            Object status = d.get("_id");
            if (status != null) {
                try {
                    result.put(BookingStatus.valueOf(status.toString()), ((Number) d.get("count")).longValue());
                } catch (IllegalArgumentException ignored) {
                    // unknown legacy status value: not counted
                }
            }
        }
        return result;
    }

    @Override
    public List<DailyCount> countCreatedPerDay(LocalDate from, LocalDate to) {
        assertStatsAccess();
        assertDateRange(from, to);
        Instant start = from.atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant();
        Query query = new Query(Criteria.where("createdAt").gte(start).lt(end));
        query.fields().include("createdAt");

        Map<LocalDate, Long> days = new LinkedHashMap<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            days.put(d, 0L);
        }
        for (Booking b : mongoTemplate.find(query, Booking.class)) {
            LocalDate d = b.getCreatedAt().atZone(SlotServiceImpl.BUSINESS_ZONE).toLocalDate();
            days.computeIfPresent(d, (k, v) -> v + 1);
        }
        return days.entrySet().stream().map(e -> new DailyCount(e.getKey(), e.getValue())).toList();
    }

    private static void assertDateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from and to are required, from <= to");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAY_RANGE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE",
                    "date range must be at most " + MAX_DAY_RANGE + " days");
        }
    }

    @Override
    public FulfillmentRates getPlatformFulfillmentRates(LocalDate from, LocalDate to) {
        assertStatsAccess();
        assertDateRange(from, to);
        Outcomes outcomes = new Outcomes();
        bookingsWithSlotIn(startOf(from), startOf(to.plusDays(1))).forEach(outcomes::add);
        return new FulfillmentRates(from, to, outcomes.total, outcomes.completed, outcomes.cancelledByCustomer,
                outcomes.cancelledByProvider, outcomes.providerWithdrawn, outcomes.declined, outcomes.expired,
                outcomes.refunded, outcomes.openDisputes, outcomes.rate());
    }

    @Override
    public List<ProviderCompletion> getTopProvidersByCompletedBookings(int limit, LocalDate from, LocalDate to) {
        assertStatsAccess();
        if (limit < 1 || limit > MAX_TOP_PROVIDERS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LIMIT",
                    "limit must be between 1 and " + MAX_TOP_PROVIDERS);
        }
        assertDateRange(from, to);
        Map<String, Outcomes> byProvider = new HashMap<>();
        for (Booking b : bookingsWithSlotIn(startOf(from), startOf(to.plusDays(1)))) {
            if (b.getProviderId() != null) {
                byProvider.computeIfAbsent(b.getProviderId(), k -> new Outcomes()).add(b);
            }
        }
        Comparator<ProviderCompletion> order = Comparator.comparingLong(ProviderCompletion::completed).reversed()
                .thenComparing(ProviderCompletion::completionRatePercent,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ProviderCompletion::providerId);
        return byProvider.entrySet().stream()
                .filter(e -> e.getValue().completed > 0)
                .map(e -> new ProviderCompletion(e.getKey(), e.getValue().completed,
                        e.getValue().cancelledByProvider, e.getValue().refunded, e.getValue().rate()))
                .sorted(order)
                .limit(limit)
                .toList();
    }

    @Override
    public PublicProviderMetrics getPublicProviderMetrics(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return PublicProviderMetrics.EMPTY;
        }
        String id = providerId.trim();
        long completed = mongoTemplate.count(new Query(Criteria.where("providerId").is(id)
                .and("status").is(BookingStatus.COMPLETED)), Booking.class);
        long cancelled = mongoTemplate.count(new Query(Criteria.where("providerId").is(id)
                .and("status").in(BookingStatus.CANCELLED_BY_PROVIDER, BookingStatus.REFUNDED,
                        BookingStatus.PARTIALLY_REFUNDED)), Booking.class);
        long denominator = completed + cancelled;
        Double completionRate = denominator == 0 ? null : (double) completed / denominator;

        Query responseQuery = new Query(Criteria.where("providerId").is(id)
                .and("acceptedAt").ne(null)
                .and("createdAt").ne(null))
                .with(Sort.by(Sort.Order.desc("createdAt")))
                .limit(50);
        List<Booking> recent = mongoTemplate.find(responseQuery, Booking.class);
        long totalSeconds = 0;
        int measured = 0;
        for (Booking booking : recent) {
            if (booking.getCreatedAt() == null || booking.getAcceptedAt() == null) {
                continue;
            }
            long seconds = Duration.between(booking.getCreatedAt(), booking.getAcceptedAt()).getSeconds();
            if (seconds >= 0) {
                totalSeconds += seconds;
                measured++;
            }
        }
        return new PublicProviderMetrics(completed, completionRate, responseTimeText(totalSeconds, measured));
    }

    @Override
    public Map<String, PublicProviderMetrics> getPublicProviderMetrics(Collection<String> providerIds) {
        if (providerIds == null || providerIds.isEmpty()) {
            return Map.of();
        }
        Set<String> ids = new HashSet<>();
        for (String providerId : providerIds) {
            if (providerId != null && !providerId.isBlank()) {
                ids.add(providerId.trim());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }

        Document completedCondition = new Document("$eq", List.of("$status", BookingStatus.COMPLETED.name()));
        Document cancelledCondition = new Document("$in", List.of("$status", List.of(
                BookingStatus.CANCELLED_BY_PROVIDER.name(), BookingStatus.REFUNDED.name(),
                BookingStatus.PARTIALLY_REFUNDED.name())));
        Document outcomeGroup = new Document("$group", new Document("_id", "$providerId")
                .append("completed", countWhen(completedCondition))
                .append("cancelled", countWhen(cancelledCondition)));

        Criteria outcomesMatch = Criteria.where("providerId").in(ids).and("status").in(
                BookingStatus.COMPLETED, BookingStatus.CANCELLED_BY_PROVIDER,
                BookingStatus.REFUNDED, BookingStatus.PARTIALLY_REFUNDED);
        Map<String, long[]> outcomes = new HashMap<>();
        for (Document row : mongoTemplate.aggregate(Aggregation.newAggregation(
                Aggregation.match(outcomesMatch), context -> outcomeGroup), Booking.class, Document.class)
                .getMappedResults()) {
            outcomes.put(row.getString("_id"),
                    new long[] {number(row, "completed"), number(row, "cancelled")});
        }

        Document recentWindow = new Document("$setWindowFields",
                new Document("partitionBy", "$providerId")
                        .append("sortBy", new Document("createdAt", -1))
                        .append("output", new Document("rowNumber",
                                new Document("$documentNumber", new Document()))));
        Document topRecent = new Document("$match", new Document("rowNumber", new Document("$lte", 50)));
        Document responseGroup = new Document("$group", new Document("_id", "$providerId")
                .append("totalSeconds", new Document("$sum", new Document("$divide",
                        List.of(new Document("$subtract", List.of("$acceptedAt", "$createdAt")), 1000))))
                .append("measured", new Document("$sum", 1)));
        Document acceptedAfterCreated = new Document("$match",
                new Document("$expr", new Document("$gte", List.of("$acceptedAt", "$createdAt"))));

        Criteria responseMatch = Criteria.where("providerId").in(ids)
                .and("acceptedAt").ne(null)
                .and("createdAt").ne(null);
        Map<String, String> responseTimes = new HashMap<>();
        for (Document row : mongoTemplate.aggregate(Aggregation.newAggregation(
                Aggregation.match(responseMatch),
                context -> acceptedAfterCreated,
                context -> recentWindow,
                context -> topRecent,
                context -> responseGroup), Booking.class, Document.class).getMappedResults()) {
            responseTimes.put(row.getString("_id"), responseTimeText(
                    number(row, "totalSeconds"), (int) number(row, "measured")));
        }

        Map<String, PublicProviderMetrics> result = new LinkedHashMap<>();
        for (String id : ids) {
            long[] counts = outcomes.getOrDefault(id, new long[2]);
            long denominator = counts[0] + counts[1];
            Double completionRate = denominator == 0 ? null : (double) counts[0] / denominator;
            result.put(id, new PublicProviderMetrics(counts[0], completionRate, responseTimes.get(id)));
        }
        return result;
    }

    private static String responseTimeText(long totalSeconds, int measured) {
        if (measured <= 0) {
            return null;
        }
        long averageMinutes = Math.max(1, Math.round((double) totalSeconds / measured / 60.0));
        return averageMinutes < 60
                ? "Replies within " + averageMinutes + " min"
                : "Replies within " + Math.max(1, Math.round(averageMinutes / 60.0)) + " hr";
    }

    @Override
    public List<MonthlyCompletion> getSixMonthCompletionHistory() {
        assertStatsAccess();
        YearMonth thisMonth = YearMonth.now(clock.withZone(SlotServiceImpl.BUSINESS_ZONE));
        YearMonth firstMonth = thisMonth.minusMonths(MONTHS - 1L);
        Map<YearMonth, Outcomes> months = new LinkedHashMap<>();
        for (int i = 0; i < MONTHS; i++) {
            months.put(firstMonth.plusMonths(i), new Outcomes());
        }
        for (Booking b : bookingsWithSlotIn(startOf(firstMonth.atDay(1)),
                startOf(thisMonth.plusMonths(1).atDay(1)))) {
            YearMonth month = YearMonth.from(b.getSlotStart().atZone(SlotServiceImpl.BUSINESS_ZONE));
            Outcomes outcomes = months.get(month);
            if (outcomes != null) {
                outcomes.add(b);
            }
        }
        return months.entrySet().stream()
                .map(e -> new MonthlyCompletion(e.getKey(), e.getValue().completed,
                        e.getValue().cancelledByProvider, e.getValue().refunded, e.getValue().rate()))
                .toList();
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant();
    }

    /** Bookings whose slot starts in [start, end); only the fields the outcome counting needs. */
    private List<Booking> bookingsWithSlotIn(Instant start, Instant end) {
        Query query = new Query(Criteria.where("slotStart").gte(start).lt(end));
        query.fields().include("providerId", "status", "slotStart", "timeline");
        return mongoTemplate.find(query, Booking.class);
    }

    /** Counts each booking once by its current status (rules in {@link FulfillmentRates}). */
    private static final class Outcomes {
        private long total;
        private long completed;
        private long cancelledByCustomer;
        private long cancelledByProvider;
        private long providerWithdrawn;
        private long declined;
        private long expired;
        private long refunded;
        private long openDisputes;

        void add(Booking b) {
            total++;
            if (b.getStatus() == null) {
                return;
            }
            switch (b.getStatus()) {
                case COMPLETED -> completed++;
                case CANCELLED_BY_CUSTOMER -> cancelledByCustomer++;
                case CANCELLED_BY_PROVIDER -> {
                    if (providerCancellationCounts(b)) {
                        cancelledByProvider++;
                    } else {
                        providerWithdrawn++;
                    }
                }
                case DECLINED -> declined++;
                case EXPIRED -> expired++;
                case REFUNDED, PARTIALLY_REFUNDED -> refunded++;
                case DISPUTED -> openDisputes++;
                default -> {
                    // still open (pending, awaiting payment, confirmed, in progress, completion pending)
                }
            }
        }

        /** Same rule as the cancellation limits: only a cancellation after confirmation counts. */
        private static boolean providerCancellationCounts(Booking b) {
            BookingStatusChange last = null;
            for (BookingStatusChange c : b.getTimeline() == null ? List.<BookingStatusChange>of() : b.getTimeline()) {
                if (c.getToStatus() == BookingStatus.CANCELLED_BY_PROVIDER) {
                    last = c;
                }
            }
            return last != null && CancellationTracker.counts(last);
        }

        Double rate() {
            long finished = completed + cancelledByProvider + refunded;
            if (finished == 0) {
                return null;
            }
            return BigDecimal.valueOf(completed * 100L)
                    .divide(BigDecimal.valueOf(finished), 1, RoundingMode.HALF_UP)
                    .doubleValue();
        }
    }

    /** Admin roles, or a background job (no user and no HTTP request). */
    private static void assertStatsAccess() {
        if (CurrentUser.isAuthenticated()) {
            if (!STATS_ROLES.contains(CurrentUser.getRole())) {
                throw new AccessDeniedException("Access denied: booking stats are for admins only");
            }
            return;
        }
        if (RequestContextHolder.getRequestAttributes() != null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required");
        }
    }

    static BookingSummary toSummary(Booking b) {
        return new BookingSummary(b.getId(), b.getRef(), b.getStatus(), b.getCustomerId(), b.getProviderId(),
                b.getListingId(), b.getPriceSnapshot() == null ? null : b.getPriceSnapshot().serviceTitle(),
                b.getPriceSnapshot() == null ? null : b.getPriceSnapshot().categoryId(),
                b.getSlotStart(), b.getSlotEnd());
    }

    @Override
    public List<BookingSummary> findBookingsBySlotEnd(BookingStatus status, Instant slotEndFrom, Instant slotEndTo,
                                                      Instant afterSlotEnd, String afterBookingId, int limit) {
        assertStatsAccess();
        assertLimit(limit);
        if (status == null || slotEndFrom == null || slotEndTo == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "status, slotEndFrom and slotEndTo are required");
        }
        Criteria window = Criteria.where("status").is(status).and("slotEnd").gte(slotEndFrom).lt(slotEndTo);
        Criteria criteria = window;
        if (afterSlotEnd != null) {
            Criteria after = afterBookingId == null
                    ? Criteria.where("slotEnd").gt(afterSlotEnd)
                    : new Criteria().orOperator(
                            Criteria.where("slotEnd").gt(afterSlotEnd),
                            new Criteria().andOperator(Criteria.where("slotEnd").is(afterSlotEnd),
                                    Criteria.where("id").gt(afterBookingId)));
            criteria = new Criteria().andOperator(window, after);
        }
        Query query = new Query(criteria)
                .with(Sort.by(Sort.Order.asc("slotEnd"), Sort.Order.asc("id")))
                .limit(limit);
        return mongoTemplate.find(query, Booking.class).stream().map(BookingStatsFacadeImpl::toSummary).toList();
    }
}
