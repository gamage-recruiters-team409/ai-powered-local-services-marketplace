package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.CompletionRateHistorySection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.DisputesColumn;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.MetricColumn;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.MetricItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.ProviderDirectorySection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.ProviderRow;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.RatingColumn;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.TopProvidersSection;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingUserStats;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

/**
 * Aggregates provider analytics and performance directory data for the ADMIN console (WP09).
 * Real dispute counts per provider; unavailable external aggregates return available: false.
 */
@Service
public class AdminProviderAnalyticsService {

    private static final Logger log = LoggerFactory.getLogger(AdminProviderAnalyticsService.class);
    private static final String BOM = "\uFEFF";
    private static final String FORMULA_START = "=+-@\t\r";
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(COLOMBO_ZONE);

    private final MongoTemplate mongoTemplate;
    private final Optional<ProviderVerificationFacade> verificationFacade;
    private final Optional<ReviewRatingFacade> ratingFacade;
    private final Optional<BookingStatsFacade> bookingStatsFacade;
    private final Optional<UserDirectoryPort> userDirectory;
    private final Clock clock;

    public record CsvExport(byte[] bytes, String filename, int rows) {}

    @Autowired
    public AdminProviderAnalyticsService(MongoTemplate mongoTemplate,
                                         Optional<ProviderVerificationFacade> verificationFacade,
                                         Optional<ReviewRatingFacade> ratingFacade,
                                         Optional<BookingStatsFacade> bookingStatsFacade,
                                         Optional<UserDirectoryPort> userDirectory) {
        this(mongoTemplate, verificationFacade, ratingFacade, bookingStatsFacade, userDirectory, Clock.system(COLOMBO_ZONE));
    }

    public AdminProviderAnalyticsService(MongoTemplate mongoTemplate,
                                         Optional<ProviderVerificationFacade> verificationFacade,
                                         Optional<ReviewRatingFacade> ratingFacade,
                                         Optional<BookingStatsFacade> bookingStatsFacade,
                                         Optional<UserDirectoryPort> userDirectory,
                                         Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.verificationFacade = verificationFacade;
        this.ratingFacade = ratingFacade;
        this.bookingStatsFacade = bookingStatsFacade;
        this.userDirectory = userDirectory;
        this.clock = clock;
    }

    public AdminProviderAnalyticsResponse getAnalytics(String range, String category, String search, int page, int size) {
        int validPage = Math.max(0, page);
        int validSize = (size > 0 && size <= 100) ? size : 20;

        // 1-4. Top Cards: unavailable because WP02/WP08/WP05 lack whole-marketplace aggregate endpoints
        MetricItem activeProviders = MetricItem.unavailable(
                "WP02 Provider Verification",
                "Active provider metrics connect once WP02 Verification integration is available"
        );
        MetricItem averageRating = MetricItem.unavailable(
                "WP08 Reviews",
                "Marketplace average rating connects once WP08 Reviews integration is available"
        );
        MetricItem completionRate = MetricItem.unavailable(
                "WP05 Booking System",
                "Platform completion rate connects once WP05 Booking integration is available"
        );
        MetricItem cancellationRate = MetricItem.unavailable(
                "WP05 Booking System",
                "Cancellation rate connects once WP05 Booking integration is available"
        );

        // 5-6. Charts
        TopProvidersSection topProviders = new TopProvidersSection(
                false,
                "WP05 Booking System",
                "Top providers ranking connects once WP05 Booking integration is available",
                List.of()
        );
        CompletionRateHistorySection history = new CompletionRateHistorySection(
                false,
                "WP05 Booking System",
                "Completion rate history connects once WP05 Booking integration is available",
                92.0,
                List.of()
        );

        // 7. Directory Table
        ProviderDirectorySection directory = fetchProviderDirectory(category, search, validPage, validSize);

        return new AdminProviderAnalyticsResponse(
                activeProviders,
                averageRating,
                completionRate,
                cancellationRate,
                topProviders,
                history,
                directory
        );
    }

    public CsvExport exportDirectoryCsv(String range, String category, String search) {
        ProviderDirectorySection directory = fetchProviderDirectory(category, search, 0, 5000);

        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Provider ID,Name,Category,Joined Date,Verified,Bookings,Rating,Reviews,Cancellation Rate,Disputes Total,Disputes Under Review,Disputes Resolved\r\n");

        for (ProviderRow row : directory.rows()) {
            String joinedStr = row.joinedDate() != null ? DATE_FORMATTER.format(row.joinedDate()) : "";
            String ratingStr = row.rating().available() ? String.format("%.1f", row.rating().average()) : "Unavailable";
            String reviewsStr = row.rating().available() ? String.valueOf(row.rating().reviewCount()) : "0";
            String bookingsStr = row.bookings().available() ? String.valueOf(row.bookings().value()) : "Unavailable";
            String cancelStr = row.cancellationRate().available() ? String.valueOf(row.cancellationRate().value()) : "Unavailable";

            sb.append(cell(row.providerId())).append(',')
              .append(cell(row.name())).append(',')
              .append(cell(row.category())).append(',')
              .append(cell(joinedStr)).append(',')
              .append(cell(row.verified() ? "VERIFIED" : "UNVERIFIED")).append(',')
              .append(cell(bookingsStr)).append(',')
              .append(cell(ratingStr)).append(',')
              .append(cell(reviewsStr)).append(',')
              .append(cell(cancelStr)).append(',')
              .append(cell(String.valueOf(row.disputes().total()))).append(',')
              .append(cell(String.valueOf(row.disputes().underReview()))).append(',')
              .append(cell(String.valueOf(row.disputes().resolved()))).append("\r\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("provider-analytics-%s.csv", LocalDate.now(COLOMBO_ZONE));
        return new CsvExport(bytes, filename, directory.rows().size());
    }

    private ProviderDirectorySection fetchProviderDirectory(String category, String search, int page, int size) {
        Query query = new Query();
        List<Criteria> criteriaList = new ArrayList<>();

        if (category != null && !category.isBlank() && !"all".equalsIgnoreCase(category.strip())) {
            criteriaList.add(Criteria.where("categoryIds").is(category.strip()));
        }

        if (search != null && !search.isBlank()) {
            String sanitized = Pattern.quote(search.strip());
            criteriaList.add(new Criteria().orOperator(
                    Criteria.where("displayName").regex(sanitized, "i"),
                    Criteria.where("userId").regex(sanitized, "i")
            ));
        }

        if (!criteriaList.isEmpty()) {
            query.addCriteria(new Criteria().andOperator(criteriaList.toArray(new Criteria[0])));
        }

        long totalElements = mongoTemplate.count(query, ProviderProfile.class);
        query.with(Sort.by(Sort.Direction.DESC, "createdAt", "_id"))
                .skip((long) page * size)
                .limit(size);

        List<ProviderProfile> profiles = mongoTemplate.find(query, ProviderProfile.class);

        // Fallback: if no ProviderProfiles found in collection, fallback to querying Users with Role.PROVIDER
        if (profiles.isEmpty() && totalElements == 0) {
            Query userQuery = Query.query(Criteria.where("role").is(Role.PROVIDER));
            if (search != null && !search.isBlank()) {
                String sanitized = Pattern.quote(search.strip());
                userQuery.addCriteria(new Criteria().orOperator(
                        Criteria.where("fullName").regex(sanitized, "i"),
                        Criteria.where("_id").regex(sanitized, "i")
                ));
            }
            totalElements = mongoTemplate.count(userQuery, User.class);
            userQuery.with(Sort.by(Sort.Direction.DESC, "createdAt", "_id"))
                    .skip((long) page * size)
                    .limit(size);
            List<User> providerUsers = mongoTemplate.find(userQuery, User.class);

            List<ProviderRow> rows = providerUsers.stream()
                    .map(u -> buildRow(u.getId(), u.getName(), "General Services", u.getCreatedAt()))
                    .toList();
            int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / size));
            return new ProviderDirectorySection(rows, page, size, totalElements, totalPages);
        }

        List<ProviderRow> rows = new ArrayList<>();
        for (ProviderProfile profile : profiles) {
            String providerId = profile.getUserId() != null ? profile.getUserId() : profile.getId();
            String name = profile.getDisplayName();
            if (name == null || name.isBlank()) {
                name = userDirectory.flatMap(u -> u.findDisplayName(providerId)).orElse("Provider");
            }
            String categoryStr = (profile.getCategoryIds() != null && !profile.getCategoryIds().isEmpty())
                    ? profile.getCategoryIds().get(0)
                    : "General Services";
            Instant joinedDate = extractInstant(profile.getCreatedAt());

            rows.add(buildRow(providerId, name, categoryStr, joinedDate));
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / size));
        return new ProviderDirectorySection(rows, page, size, totalElements, totalPages);
    }

    private ProviderRow buildRow(String providerId, String name, String category, Instant joinedDate) {
        // Verification from WP02 facade if present
        boolean verified = false;
        if (verificationFacade.isPresent()) {
            try {
                verified = verificationFacade.get().isApprovedProvider(providerId);
            } catch (Exception e) {
                log.debug("event=VERIFICATION_CHECK_FAILED providerId={}", providerId);
            }
        }

        // Rating from WP08 facade if present
        RatingColumn ratingCol;
        if (ratingFacade.isPresent()) {
            try {
                RatingAggregate agg = ratingFacade.get().getProviderRating(providerId);
                ratingCol = new RatingColumn(agg.ratingAvg(), (int) agg.ratingCount(), true, "ReviewRatingFacade");
            } catch (Exception e) {
                ratingCol = new RatingColumn(null, 0, false, "WP08 Reviews");
            }
        } else {
            ratingCol = new RatingColumn(null, 0, false, "WP08 Reviews");
        }

        // Bookings & Cancellation rate from WP05 BookingStatsFacade if present
        MetricColumn bookingsCol;
        MetricColumn cancellationCol;
        if (bookingStatsFacade.isPresent()) {
            try {
                BookingUserStats stats = bookingStatsFacade.get().getUserStats(providerId);
                bookingsCol = MetricColumn.available(stats.total(), "BookingStatsFacade");
                double cancelRate = stats.total() > 0
                        ? Math.round(((double) stats.cancelled() / stats.total() * 100.0) * 10.0) / 10.0
                        : 0.0;
                cancellationCol = MetricColumn.available(cancelRate, "BookingStatsFacade");
            } catch (Exception e) {
                log.debug("event=BOOKING_STATS_FETCH_FAILED providerId={}", providerId);
                bookingsCol = MetricColumn.unavailable("WP05 Booking System");
                cancellationCol = MetricColumn.unavailable("WP05 Booking System");
            }
        } else {
            bookingsCol = MetricColumn.unavailable("WP05 Booking System");
            cancellationCol = MetricColumn.unavailable("WP05 Booking System");
        }

        // Real dispute counts from DisputeRepository
        DisputesColumn disputesCol = fetchDisputesForProvider(providerId);

        return new ProviderRow(
                providerId,
                name,
                category,
                joinedDate,
                verified,
                bookingsCol,
                ratingCol,
                cancellationCol,
                disputesCol
        );
    }

    private DisputesColumn fetchDisputesForProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return new DisputesColumn(0, 0, 0, true, "DisputeService");
        }

        Query totalQuery = Query.query(new Criteria().andOperator(
                Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                Criteria.where("providerId").is(providerId)
        ));
        long total = mongoTemplate.count(totalQuery, Dispute.class);

        Query openQuery = Query.query(new Criteria().andOperator(
                Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                Criteria.where("providerId").is(providerId),
                Criteria.where("status").in(DisputeStatus.UNDER_REVIEW, DisputeStatus.AWAITING_RESPONSE, DisputeStatus.APPEALED)
        ));
        long underReview = mongoTemplate.count(openQuery, Dispute.class);

        Query resolvedQuery = Query.query(new Criteria().andOperator(
                Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                Criteria.where("providerId").is(providerId),
                Criteria.where("status").in(DisputeStatus.RESOLVED, DisputeStatus.RESOLVED_FINAL, DisputeStatus.CLOSED)
        ));
        long resolved = mongoTemplate.count(resolvedQuery, Dispute.class);

        return new DisputesColumn(total, underReview, resolved, true, "DisputeService");
    }

    private static Instant extractInstant(Object obj) {
        if (obj == null) return null;
        if (obj instanceof Instant inst) return inst;
        if (obj instanceof java.util.Date d) return d.toInstant();
        try {
            return Instant.parse(obj.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
