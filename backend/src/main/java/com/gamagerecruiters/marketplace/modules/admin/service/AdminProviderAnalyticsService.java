package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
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
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingUserStats;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.FulfillmentRates;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.MonthlyCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.ProviderCompletion;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryResponse;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryTreeResponse;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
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
    private static final ExecutorService FACADE_POOL = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "provider-analytics-worker");
        t.setDaemon(true);
        return t;
    });

    private final MongoTemplate mongoTemplate;
    private final Optional<ProviderVerificationFacade> verificationFacade;
    private final Optional<ReviewRatingFacade> ratingFacade;
    private final Optional<BookingStatsFacade> bookingStatsFacade;
    private final Optional<UserDirectoryPort> userDirectory;
    private final Optional<CategoryService> categoryService;
    private final Clock clock;

    public record CsvExport(byte[] bytes, String filename, int rows) {}

    @Autowired
    public AdminProviderAnalyticsService(MongoTemplate mongoTemplate,
                                         Optional<ProviderVerificationFacade> verificationFacade,
                                         Optional<ReviewRatingFacade> ratingFacade,
                                         Optional<BookingStatsFacade> bookingStatsFacade,
                                         Optional<UserDirectoryPort> userDirectory,
                                         Optional<CategoryService> categoryService) {
        this(mongoTemplate, verificationFacade, ratingFacade, bookingStatsFacade, userDirectory, categoryService,
                Clock.system(COLOMBO_ZONE));
    }

    public AdminProviderAnalyticsService(MongoTemplate mongoTemplate,
                                         Optional<ProviderVerificationFacade> verificationFacade,
                                         Optional<ReviewRatingFacade> ratingFacade,
                                         Optional<BookingStatsFacade> bookingStatsFacade,
                                         Optional<UserDirectoryPort> userDirectory,
                                         Clock clock) {
        this(mongoTemplate, verificationFacade, ratingFacade, bookingStatsFacade, userDirectory, Optional.empty(), clock);
    }

    public AdminProviderAnalyticsService(MongoTemplate mongoTemplate,
                                         Optional<ProviderVerificationFacade> verificationFacade,
                                         Optional<ReviewRatingFacade> ratingFacade,
                                         Optional<BookingStatsFacade> bookingStatsFacade,
                                         Optional<UserDirectoryPort> userDirectory,
                                         Optional<CategoryService> categoryService,
                                         Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.verificationFacade = verificationFacade;
        this.ratingFacade = ratingFacade;
        this.bookingStatsFacade = bookingStatsFacade;
        this.userDirectory = userDirectory;
        this.categoryService = categoryService;
        this.clock = clock;
    }

    public AdminProviderAnalyticsResponse getAnalytics(String range, String category, String search, int page, int size) {
        return getAnalytics(range, category, search, page, size, null);
    }

    public AdminProviderAnalyticsResponse getAnalytics(String range, String category, String search, int page, int size,
                                                     String historyPeriod) {
        int validPage = Math.max(0, page);
        int validSize = (size > 0 && size <= 100) ? size : 20;

        int days = parseRangeDays(range);
        LocalDate to = LocalDate.now(clock.withZone(COLOMBO_ZONE));
        LocalDate from = to.minusDays(days - 1L);

        // 1-6. Run top-level facade calls in parallel (propagating SecurityContext for @PreAuthorize)
        SecurityContext secCtx = SecurityContextHolder.getContext();
        Map<String, String> categoryNames = loadCategoryNames();

        CompletableFuture<MetricItem> activeFut = supplyWithSecurity(secCtx, this::computeActiveProviders);
        CompletableFuture<MetricItem> ratingFut = supplyWithSecurity(secCtx, this::computeAverageRating);
        CompletableFuture<FulfillmentRates> ratesFut = supplyWithSecurity(secCtx, () -> fetchFulfillmentRates(from, to));
        CompletableFuture<TopProvidersSection> topFut = supplyWithSecurity(secCtx, () -> computeTopProviders(from, to, categoryNames));
        CompletableFuture<CompletionRateHistorySection> histFut = supplyWithSecurity(secCtx, () -> computeCompletionRateHistory(historyPeriod));
        CompletableFuture<ProviderDirectorySection> dirFut = supplyWithSecurity(secCtx, () -> fetchProviderDirectory(category, search, validPage, validSize, categoryNames));

        MetricItem activeProviders = activeFut.join();
        MetricItem averageRating = ratingFut.join();

        MetricItem completionRate;
        MetricItem cancellationRate;
        FulfillmentRates rates = ratesFut.join();
        if (bookingStatsFacade.isEmpty()) {
            completionRate = MetricItem.unavailable("WP05 Booking System",
                    "Platform completion rate connects once WP05 Booking integration is available");
            cancellationRate = MetricItem.unavailable("WP05 Booking System",
                    "Cancellation rate connects once WP05 Booking integration is available");
        } else if (rates != null) {
            String completionVal = rates.completionRatePercent() != null
                    ? rates.completionRatePercent() + "%"
                    : null;
            Map<String, Object> completionMeta = new HashMap<>();
            completionMeta.put("completed", rates.completed());
            completionMeta.put("cancelledByProvider", rates.cancelledByProvider());
            completionMeta.put("refundedAfterDispute", rates.refundedAfterDispute());
            completionMeta.put("totalBookings", rates.totalBookings());
            completionRate = MetricItem.available(completionVal, "BookingStatsFacade", completionMeta);

            String cancelVal = rates.totalBookings() > 0
                    ? (Math.round(((double) rates.cancelledByProvider() / rates.totalBookings() * 100.0) * 10.0) / 10.0) + "%"
                    : null;
            cancellationRate = MetricItem.available(cancelVal, "BookingStatsFacade",
                    Map.of("cancelledByProvider", rates.cancelledByProvider(), "totalBookings", rates.totalBookings()));
        } else {
            completionRate = MetricItem.unavailable("WP05 Booking System", "Fulfillment rates unavailable");
            cancellationRate = MetricItem.unavailable("WP05 Booking System", "Cancellation rate unavailable");
        }

        TopProvidersSection topProviders = topFut.join();
        CompletionRateHistorySection history = histFut.join();
        ProviderDirectorySection directory = dirFut.join();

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

    private FulfillmentRates fetchFulfillmentRates(LocalDate from, LocalDate to) {
        if (bookingStatsFacade.isEmpty()) {
            return null;
        }
        try {
            return bookingStatsFacade.get().getPlatformFulfillmentRates(from, to);
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_FULFILLMENT_FAILED cause={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static <T> CompletableFuture<T> supplyWithSecurity(SecurityContext ctx, java.util.function.Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(() -> {
            SecurityContext prev = SecurityContextHolder.getContext();
            try {
                SecurityContextHolder.setContext(ctx);
                return supplier.get();
            } finally {
                SecurityContextHolder.setContext(prev);
            }
        }, FACADE_POOL);
    }

    private static int parseRangeDays(String range) {
        if ("today".equalsIgnoreCase(range) || "1d".equalsIgnoreCase(range)) return 1;
        if ("7d".equalsIgnoreCase(range)) return 7;
        if ("90d".equalsIgnoreCase(range)) return 90;
        return 30;
    }

    private MetricItem computeActiveProviders() {
        if (verificationFacade.isEmpty()) {
            return MetricItem.unavailable("WP02 Provider Verification",
                    "Active provider metrics connect once WP02 Verification integration is available");
        }
        try {
            long approvedCount = verificationFacade.get().countApprovedProviders();
            return MetricItem.available(approvedCount, "ProviderVerificationFacade", Map.of());
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_ACTIVE_COUNT_FAILED cause={}", e.getClass().getSimpleName());
            return MetricItem.unavailable("WP02 Provider Verification", "Active provider count unavailable");
        }
    }

    private MetricItem computeAverageRating() {
        if (ratingFacade.isEmpty()) {
            return MetricItem.unavailable("WP08 Reviews",
                    "Marketplace average rating connects once WP08 Reviews integration is available");
        }
        try {
            RatingAggregate agg = ratingFacade.get().getMarketplaceAverageRating();
            if (agg == null) {
                return MetricItem.unavailable("WP08 Reviews", "Marketplace average rating unavailable");
            }
            return MetricItem.available(agg.ratingAvg(), "ReviewRatingFacade",
                    Map.of("reviewCount", agg.ratingCount()));
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_RATING_FAILED cause={}", e.getClass().getSimpleName());
            return MetricItem.unavailable("WP08 Reviews", "Marketplace average rating unavailable");
        }
    }

    private TopProvidersSection computeTopProviders(LocalDate from, LocalDate to, Map<String, String> categoryNames) {
        if (bookingStatsFacade.isEmpty()) {
            return new TopProvidersSection(false, "WP05 Booking System",
                    "Top providers ranking connects once WP05 Booking integration is available", List.of());
        }
        try {
            List<ProviderCompletion> list = bookingStatsFacade.get().getTopProvidersByCompletedBookings(5, from, to);
            if (list == null) {
                list = List.of();
            }
            List<AdminProviderAnalyticsResponse.TopProviderItem> items = list.stream()
                    .map(pc -> resolveTopProviderItem(pc.providerId(), pc.completed(), categoryNames))
                    .toList();
            return new TopProvidersSection(true, "BookingStatsFacade", null, items);
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_TOP_PROVIDERS_FAILED cause={}", e.getClass().getSimpleName());
            return new TopProvidersSection(false, "WP05 Booking System", "Top providers unavailable", List.of());
        }
    }

    private AdminProviderAnalyticsResponse.TopProviderItem resolveTopProviderItem(
            String providerId, long completedBookings, Map<String, String> categoryNames) {
        String name = userDirectory.flatMap(u -> u.findDisplayName(providerId)).orElse(null);
        String category = "General";
        try {
            ProviderProfile profile = mongoTemplate.findOne(
                    Query.query(Criteria.where("userId").is(providerId)), ProviderProfile.class);
            if (profile != null) {
                if ((name == null || name.isBlank()) && profile.getDisplayName() != null) {
                    name = profile.getDisplayName();
                }
                if (profile.getCategoryIds() != null && !profile.getCategoryIds().isEmpty()) {
                    String catId = profile.getCategoryIds().get(0);
                    category = categoryNames.getOrDefault(catId, catId);
                }
            }
        } catch (RuntimeException ignored) { }
        return new AdminProviderAnalyticsResponse.TopProviderItem(
                providerId,
                (name == null || name.isBlank()) ? "Provider" : name,
                category,
                completedBookings);
    }

    private CompletionRateHistorySection computeCompletionRateHistory(String historyPeriod) {
        if (bookingStatsFacade.isEmpty()) {
            return new CompletionRateHistorySection(false, "WP05 Booking System",
                    "Completion rate history connects once WP05 Booking integration is available", 92.0, List.of());
        }
        double benchmark = 92.0;
        try {
            if ("30d".equalsIgnoreCase(historyPeriod)) {
                LocalDate to = LocalDate.now(clock.withZone(COLOMBO_ZONE));
                LocalDate windowStart = to.minusDays(29);
                java.time.format.DateTimeFormatter labelFmt =
                        java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.ENGLISH);
                List<AdminProviderAnalyticsResponse.HistoryPoint> points = new ArrayList<>(6);
                for (int i = 0; i < 6; i++) {
                    LocalDate bucketStart = windowStart.plusDays(i * 5L);
                    LocalDate bucketEnd = bucketStart.plusDays(4L);
                    FulfillmentRates rates = bookingStatsFacade.get().getPlatformFulfillmentRates(bucketStart, bucketEnd);
                    Double pct = rates != null ? rates.completionRatePercent() : null;
                    points.add(new AdminProviderAnalyticsResponse.HistoryPoint(
                            bucketEnd.format(labelFmt), pct, benchmark));
                }
                return new CompletionRateHistorySection(true, "BookingStatsFacade", null, benchmark, points);
            }
            if ("today".equalsIgnoreCase(historyPeriod)) {
                LocalDate today = LocalDate.now(clock.withZone(COLOMBO_ZONE));
                FulfillmentRates rates = bookingStatsFacade.get().getPlatformFulfillmentRates(today, today);
                Double pct = rates != null ? rates.completionRatePercent() : null;
                return new CompletionRateHistorySection(true, "BookingStatsFacade", null, benchmark,
                        List.of(new AdminProviderAnalyticsResponse.HistoryPoint("Today (" + today + ")", pct, benchmark)));
            }
            if (historyPeriod != null && historyPeriod.matches("\\d{4}-\\d{2}")) {
                java.time.YearMonth ym = java.time.YearMonth.parse(historyPeriod);
                LocalDate start = ym.atDay(1);
                LocalDate end = ym.atEndOfMonth();
                FulfillmentRates rates = bookingStatsFacade.get().getPlatformFulfillmentRates(start, end);
                Double pct = rates != null ? rates.completionRatePercent() : null;
                return new CompletionRateHistorySection(true, "BookingStatsFacade", null, benchmark,
                        List.of(new AdminProviderAnalyticsResponse.HistoryPoint(ym.toString(), pct, benchmark)));
            }
            List<MonthlyCompletion> history = bookingStatsFacade.get().getSixMonthCompletionHistory();
            if (history == null) {
                history = List.of();
            }
            List<AdminProviderAnalyticsResponse.HistoryPoint> points = history.stream()
                    .map(mc -> new AdminProviderAnalyticsResponse.HistoryPoint(
                            mc.month() != null ? mc.month().toString() : "",
                            mc.completionRatePercent(),
                            benchmark))
                    .toList();
            return new CompletionRateHistorySection(true, "BookingStatsFacade", null, benchmark, points);
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_HISTORY_FAILED cause={}", e.getClass().getSimpleName());
            return new CompletionRateHistorySection(false, "WP05 Booking System",
                    "Completion rate history unavailable", benchmark, List.of());
        }
    }

    private Map<String, String> loadCategoryNames() {
        Map<String, String> names = new HashMap<>();
        if (categoryService.isEmpty()) {
            return names;
        }
        try {
            List<CategoryTreeResponse> trees = categoryService.get().getAllCategoriesForAdmin();
            if (trees != null) {
                for (CategoryTreeResponse root : trees) {
                    if (root == null) continue;
                    if (root.id() != null && root.name() != null) {
                        names.put(root.id(), root.name());
                    }
                    if (root.subcategories() != null) {
                        for (CategoryResponse sub : root.subcategories()) {
                            if (sub != null && sub.id() != null && sub.name() != null) {
                                names.put(sub.id(), sub.name());
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            log.debug("event=PROVIDER_ANALYTICS_CATEGORY_NAMES_FAILED cause={}", e.getClass().getSimpleName());
        }
        return names;
    }

    public CsvExport exportDirectoryCsv(String range, String category, String search) {
        ProviderDirectorySection directory = fetchProviderDirectory(category, search, 0, 5000, loadCategoryNames());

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

    private ProviderDirectorySection fetchProviderDirectory(String category, String search, int page, int size,
                                                            Map<String, String> categoryNames) {
        try {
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

            // F6 fix: Only fall back to User collection when NO filters (category/search) are applied.
            // When filters are active, an empty result means no providers match — don't bypass the filter.
            boolean hasFilters = (category != null && !category.isBlank() && !"all".equalsIgnoreCase(category.strip()))
                    || (search != null && !search.isBlank());
            if (profiles.isEmpty() && totalElements == 0 && !hasFilters) {
                Query userQuery = Query.query(Criteria.where("role").is(Role.PROVIDER));
                totalElements = mongoTemplate.count(userQuery, User.class);
                userQuery.with(Sort.by(Sort.Direction.DESC, "createdAt", "_id"))
                        .skip((long) page * size)
                        .limit(size);
                List<User> providerUsers = mongoTemplate.find(userQuery, User.class);

                List<String> userIds = providerUsers.stream().map(User::getId).toList();
                Map<String, DisputesColumn> disputesBatch = fetchDisputesBatch(userIds);
                SecurityContext ctx = SecurityContextHolder.getContext();
                List<CompletableFuture<ProviderRow>> futures = providerUsers.stream()
                        .map(u -> supplyWithSecurity(ctx, () -> buildRow(
                                u.getId(), u.getName(), null, u.getCreatedAt(), disputesBatch.get(u.getId()))))
                        .toList();
                List<ProviderRow> rows = futures.stream().map(CompletableFuture::join).toList();
                int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / size));
                return new ProviderDirectorySection(rows, page, size, totalElements, totalPages);
            }

            List<String> providerIds = profiles.stream()
                    .map(p -> p.getUserId() != null ? p.getUserId() : p.getId())
                    .toList();
            Map<String, DisputesColumn> disputesBatch = fetchDisputesBatch(providerIds);
            SecurityContext ctx = SecurityContextHolder.getContext();
            List<CompletableFuture<ProviderRow>> futures = new ArrayList<>(profiles.size());
            for (ProviderProfile profile : profiles) {
                String providerId = profile.getUserId() != null ? profile.getUserId() : profile.getId();
                String name = profile.getDisplayName();
                if (name == null || name.isBlank()) {
                    name = userDirectory.flatMap(u -> u.findDisplayName(providerId)).orElse("Provider");
                }
                String categoryStr = null;
                if (profile.getCategoryIds() != null && !profile.getCategoryIds().isEmpty()) {
                    String catId = profile.getCategoryIds().get(0);
                    categoryStr = categoryNames.getOrDefault(catId, catId);
                }
                Instant joinedDate = extractInstant(profile.getCreatedAt());
                String finalName = name;
                String finalCategory = categoryStr;
                DisputesColumn preloadedDisputes = disputesBatch.get(providerId);
                futures.add(supplyWithSecurity(ctx, () ->
                        buildRow(providerId, finalName, finalCategory, joinedDate, preloadedDisputes)));
            }
            List<ProviderRow> rows = futures.stream().map(CompletableFuture::join).toList();

            int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / size));
            return new ProviderDirectorySection(rows, page, size, totalElements, totalPages);
        } catch (RuntimeException e) {
            log.warn("event=PROVIDER_ANALYTICS_DIRECTORY_FAILED cause={}", e.getClass().getSimpleName());
            return new ProviderDirectorySection(List.of(), page, size, 0L, 1);
        }
    }

    private ProviderRow buildRow(String providerId, String name, String category, Instant joinedDate,
                               DisputesColumn preloadedDisputes) {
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

        // Bookings & Cancellation rate from WP05 BookingStatsFacade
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

        // Real dispute counts from DisputeRepository (preloaded in batch when available)
        DisputesColumn disputesCol = preloadedDisputes != null ? preloadedDisputes : fetchDisputesForProvider(providerId);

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

    private Map<String, DisputesColumn> fetchDisputesBatch(List<String> providerIds) {
        Map<String, DisputesColumn> result = new HashMap<>();
        if (providerIds == null || providerIds.isEmpty()) {
            return result;
        }
        try {
            Aggregation agg = Aggregation.newAggregation(
                    Aggregation.match(new Criteria().andOperator(
                            Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                            Criteria.where("providerId").in(providerIds))),
                    Aggregation.group("providerId", "status").count().as("count"));
            var aggResults = mongoTemplate.aggregate(agg, Dispute.class, Document.class);
            if (aggResults == null) {
                return result;
            }
            Map<String, long[]> counts = new HashMap<>();
            for (String pid : providerIds) {
                counts.put(pid, new long[3]);
            }
            for (Document doc : aggResults.getMappedResults()) {
                Document idDoc = doc.get("_id", Document.class);
                if (idDoc == null) continue;
                String pid = idDoc.getString("providerId");
                String status = idDoc.getString("status");
                Object cntObj = doc.get("count");
                long cnt = cntObj instanceof Number n ? n.longValue() : 0L;
                long[] arr = counts.get(pid);
                if (arr == null) continue;
                arr[0] += cnt;
                if (DisputeStatus.UNDER_REVIEW.name().equals(status)
                        || DisputeStatus.AWAITING_RESPONSE.name().equals(status)
                        || DisputeStatus.APPEALED.name().equals(status)) {
                    arr[1] += cnt;
                } else if (DisputeStatus.RESOLVED.name().equals(status)
                        || DisputeStatus.RESOLVED_FINAL.name().equals(status)
                        || DisputeStatus.CLOSED.name().equals(status)) {
                    arr[2] += cnt;
                }
            }
            counts.forEach((pid, arr) ->
                    result.put(pid, new DisputesColumn(arr[0], arr[1], arr[2], true, "DisputeService")));
        } catch (RuntimeException e) {
            log.debug("event=PROVIDER_ANALYTICS_DISPUTES_BATCH_FAILED cause={}", e.getClass().getSimpleName());
        }
        return result;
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
