package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingListItem;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPageResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * My Bookings lists with sort, date range and search, plus the counts shown on the filter chips.
 * Customers see only their own bookings and providers only theirs (the user id comes from the token).
 *
 * <p>Priority order (default) puts what needs action first:</p>
 * <ol start="0">
 *   <li>Awaiting payment – earliest payment deadline first</li>
 *   <li>Waiting for the provider – earliest response deadline first</li>
 *   <li>In progress, completion pending, or confirmed with the start time passed – earliest first</li>
 *   <li>Confirmed and still ahead – starting soonest first</li>
 *   <li>Disputed – latest date first</li>
 *   <li>Everything else (completed, cancelled, expired …) – latest date first</li>
 * </ol>
 */
@Service
public class BookingListService {

    public enum Viewer { CUSTOMER, PROVIDER }

    public enum SortOrder { PRIORITY, DATE_ASC, DATE_DESC, CREATED_DESC, CREATED_ASC }

    static final int MAX_PAGE_SIZE = 50;
    static final int MAX_SEARCH_LENGTH = 50;
    /** Widest date range a list may ask for (a little over two years). */
    static final int MAX_RANGE_DAYS = 800;

    private final MongoTemplate mongoTemplate;
    private final Clock clock;

    @Autowired
    public BookingListService(MongoTemplate mongoTemplate) {
        this(mongoTemplate, Clock.systemUTC());
    }

    BookingListService(MongoTemplate mongoTemplate, Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.clock = clock;
    }

    public BookingPageResponse<BookingListItem> list(Viewer viewer, Set<BookingStatus> statuses, String sortText,
                                                    String fromText, String toText, String search,
                                                    int page, int size) {
        Pageable pageable = pageable(page, size);
        SortOrder sort = parseSort(sortText);
        Criteria criteria = criteria(viewer, statuses, fromText, toText, search);

        long total = mongoTemplate.count(Query.query(criteria), Booking.class);
        List<Booking> bookings = total == 0 || pageable.getOffset() >= total ? List.of()
                : sort == SortOrder.PRIORITY ? priorityPage(criteria, pageable)
                : mongoTemplate.find(Query.query(criteria).with(pageable).with(plainSort(sort)), Booking.class);

        List<BookingListItem> items = bookings.stream().map(BookingQueryServiceImpl::toListItem).toList();
        return BookingPageResponse.from(new PageImpl<>(items, pageable, total));
    }

    /** Number of bookings per status for the same date range and search (no status filter). */
    public Map<BookingStatus, Long> counts(Viewer viewer, String fromText, String toText, String search) {
        Criteria criteria = criteria(viewer, null, fromText, toText, search);
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group("status").count().as("count"));
        Map<BookingStatus, Long> counts = new EnumMap<>(BookingStatus.class);
        for (BookingStatus status : BookingStatus.values()) {
            counts.put(status, 0L);
        }
        for (Document row : mongoTemplate.aggregate(aggregation, Booking.class, Document.class).getMappedResults()) {
            Object id = row.get("_id");
            Object count = row.get("count");
            if (id == null || !(count instanceof Number number)) {
                continue;
            }
            try {
                counts.put(BookingStatus.valueOf(id.toString()), number.longValue());
            } catch (IllegalArgumentException ignored) {
                // An old status value no longer in the enum is not counted.
            }
        }
        return counts;
    }

    private List<Booking> priorityPage(Criteria criteria, Pageable pageable) {
        Date now = Date.from(Instant.now(clock));
        Document rank = new Document("$switch", new Document("branches", List.of(
                branch(eq("AWAITING_PAYMENT"), 0),
                branch(eq("PENDING_PROVIDER"), 1),
                branch(in("IN_PROGRESS", "COMPLETION_PENDING"), 2),
                branch(new Document("$and", List.of(eq("CONFIRMED"),
                        new Document("$lt", List.of("$slotStart", now)))), 2),
                branch(eq("CONFIRMED"), 3),
                branch(eq("DISPUTED"), 4)))
                .append("default", 5));
        Document slotMillis = new Document("$toLong", "$slotStart");
        Document key = new Document("$switch", new Document("branches", List.of(
                new Document("case", new Document("$gte", List.of("$_rank", 4)))
                        .append("then", new Document("$multiply", List.of(slotMillis, -1))),
                new Document("case", new Document("$eq", List.of("$_rank", 0)))
                        .append("then", new Document("$toLong",
                                new Document("$ifNull", List.of("$paymentDueAt", "$slotStart")))),
                new Document("case", new Document("$eq", List.of("$_rank", 1)))
                        .append("then", new Document("$toLong",
                                new Document("$ifNull", List.of("$responseDeadline", "$slotStart"))))))
                .append("default", slotMillis));

        AggregationOperation addRank = context -> new Document("$addFields", new Document("_rank", rank));
        AggregationOperation addKey = context -> new Document("$addFields", new Document("_key", key));
        AggregationOperation order = context -> new Document("$sort",
                new Document("_rank", 1).append("_key", 1).append("_id", 1));
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria), addRank, addKey, order,
                Aggregation.skip(pageable.getOffset()), Aggregation.limit(pageable.getPageSize()));
        return mongoTemplate.aggregate(aggregation, Booking.class, Booking.class).getMappedResults();
    }

    private static Document branch(Document condition, int value) {
        return new Document("case", condition).append("then", value);
    }

    private static Document eq(String status) {
        return new Document("$eq", List.of("$status", status));
    }

    private static Document in(String... statuses) {
        return new Document("$in", List.of("$status", List.of(statuses)));
    }

    private static Sort plainSort(SortOrder sort) {
        return switch (sort) {
            case DATE_ASC -> Sort.by(Sort.Order.asc("slotStart"), Sort.Order.asc("id"));
            case CREATED_DESC -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            case CREATED_ASC -> Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));
            default -> Sort.by(Sort.Order.desc("slotStart"), Sort.Order.desc("id"));
        };
    }

    private Criteria criteria(Viewer viewer, Set<BookingStatus> statuses, String fromText, String toText,
                              String search) {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required");
        }
        List<Criteria> parts = new ArrayList<>();
        parts.add(Criteria.where(viewer == Viewer.PROVIDER ? "providerId" : "customerId").is(userId));
        if (statuses != null && !statuses.isEmpty()) {
            parts.add(Criteria.where("status").in(statuses));
        }

        LocalDate from = parseDate(fromText, "from");
        LocalDate to = parseDate(toText, "to");
        if (from != null && to != null && to.isBefore(from)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "to must be on or after from");
        }
        if (from != null && to != null && from.plusDays(MAX_RANGE_DAYS).isBefore(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "The date range is too long");
        }
        if (from != null || to != null) {
            Criteria slot = Criteria.where("slotStart");
            if (from != null) {
                slot = slot.gte(from.atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant());
            }
            if (to != null) {
                slot = slot.lt(to.plusDays(1).atStartOfDay(SlotServiceImpl.BUSINESS_ZONE).toInstant());
            }
            parts.add(slot);
        }

        String text = search == null ? "" : search.trim();
        if (text.length() > MAX_SEARCH_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SEARCH",
                    "Search can be at most " + MAX_SEARCH_LENGTH + " characters");
        }
        if (!text.isEmpty()) {
            // Quoted, so the text is matched literally (no regular expression from the user).
            Pattern pattern = Pattern.compile(Pattern.quote(text), Pattern.CASE_INSENSITIVE);
            parts.add(new Criteria().orOperator(
                    Criteria.where("ref").regex(pattern),
                    Criteria.where("priceSnapshot.serviceTitle").regex(pattern)));
        }
        return new Criteria().andOperator(parts.toArray(new Criteria[0]));
    }

    static SortOrder parseSort(String value) {
        if (value == null || value.isBlank()) {
            return SortOrder.PRIORITY;
        }
        try {
            return SortOrder.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SORT", "Unknown sort: " + value.trim());
        }
    }

    private static LocalDate parseDate(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE", name + " must be a date in yyyy-MM-dd format");
        }
    }

    private static Pageable pageable(int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "page must be 0 or more");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE_SIZE",
                    "size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return PageRequest.of(page, size);
    }
}
