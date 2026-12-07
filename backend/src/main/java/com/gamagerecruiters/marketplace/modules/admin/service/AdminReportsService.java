package com.gamagerecruiters.marketplace.modules.admin.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminReportResponse;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryResponse;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryTreeResponse;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeDecision;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.ResolutionAction;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CategoryFinancialPerformanceSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewFlagCounts;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;

/**
 * Super Admin Reports service (SRS 13.3 / 13.5).
 * Generates aggregated report data and safe CSV exports.
 */
@Service
public class AdminReportsService {

    private static final Logger log = LoggerFactory.getLogger(AdminReportsService.class);

    private static final String FORMULA_START = "=+-@\t\r";
    private static final String BOM = "\uFEFF";
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    private final MongoTemplate mongoTemplate;
    private final Optional<ReviewRatingFacade> ratingFacade;
    private final Optional<CategoryService> categoryService;
    private final Optional<FinancialReportingFacade> financialReportingFacade;
    private final Clock clock;

    @Autowired
    public AdminReportsService(MongoTemplate mongoTemplate,
                               Optional<ReviewRatingFacade> ratingFacade,
                               Optional<CategoryService> categoryService,
                               Optional<FinancialReportingFacade> financialReportingFacade) {
        this(mongoTemplate, ratingFacade, categoryService, financialReportingFacade, Clock.systemUTC());
    }

    /** Kept for tests and callers that do not exercise the WP08-backed reports. */
    public AdminReportsService(MongoTemplate mongoTemplate, Clock clock) {
        this(mongoTemplate, Optional.empty(), Optional.empty(), Optional.empty(), clock);
    }

    /** Kept for tests that only exercise the WP08 review-facade-backed reports. */
    public AdminReportsService(MongoTemplate mongoTemplate, Optional<ReviewRatingFacade> ratingFacade, Clock clock) {
        this(mongoTemplate, ratingFacade, Optional.empty(), Optional.empty(), clock);
    }

    public AdminReportsService(MongoTemplate mongoTemplate,
                               Optional<ReviewRatingFacade> ratingFacade,
                               Optional<CategoryService> categoryService,
                               Optional<FinancialReportingFacade> financialReportingFacade,
                               Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.ratingFacade = ratingFacade;
        this.categoryService = categoryService;
        this.financialReportingFacade = financialReportingFacade;
        this.clock = clock;
    }

    public record CsvExport(byte[] bytes, String filename, int rows) {}

    public AdminReportResponse generateReport(String type, LocalDate from, LocalDate to, int page, int size) {
        String normalizedType = normalizeType(type);

        if ("disputes".equals(normalizedType) || "dispute".equals(normalizedType)) {
            return generateDisputesReport(from, to, page, size);
        } else if ("bookings".equals(normalizedType) || "bookings-summary".equals(normalizedType) || "bookings_summary".equals(normalizedType)) {
            return generateBookingsSummaryReport(from, to, page, size);
        } else if ("search-and-ai".equals(normalizedType) || "search-ai".equals(normalizedType)
                || "search_and_ai".equals(normalizedType)) {
            return generateSearchAndAiReport(from, to, page, size);
        } else if ("provider-performance".equals(normalizedType)) {
            return generateProviderPerformanceReport(from, to, page, size);
        } else if ("moderation".equals(normalizedType)) {
            return generateModerationReport(from, to, page, size);
        } else if ("category-performance".equals(normalizedType) || "categories".equals(normalizedType)) {
            return generateCategoryPerformanceReport(from, to, page, size);
        } else if ("transactions".equals(normalizedType)) {
            return generateTransactionsReport(from, to, page, size);
        } else if ("payouts".equals(normalizedType)) {
            return generatePayoutsReport(from, to, page, size);
        }

        return getUnavailableReportResponse(normalizedType);
    }

    public CsvExport exportReportCsv(String actorId, String type, LocalDate from, LocalDate to) {
        String normalizedType = normalizeType(type);

        if ("disputes".equals(normalizedType) || "dispute".equals(normalizedType)) {
            return exportDisputesCsv(actorId, from, to);
        } else if ("bookings".equals(normalizedType) || "bookings-summary".equals(normalizedType) || "bookings_summary".equals(normalizedType)) {
            return exportBookingsSummaryCsv(actorId, from, to);
        } else if ("search-and-ai".equals(normalizedType) || "search-ai".equals(normalizedType)
                || "search_and_ai".equals(normalizedType)) {
            return exportSearchAndAiCsv(actorId, from, to);
        } else if ("provider-performance".equals(normalizedType)) {
            return exportProviderPerformanceCsv(actorId, from, to);
        } else if ("moderation".equals(normalizedType)) {
            return exportModerationCsv(actorId, from, to);
        } else if ("category-performance".equals(normalizedType) || "categories".equals(normalizedType)) {
            return exportCategoryPerformanceCsv(actorId, from, to);
        } else if ("transactions".equals(normalizedType)) {
            return exportTransactionsCsv(actorId, from, to);
        } else if ("payouts".equals(normalizedType)) {
            return exportPayoutsCsv(actorId, from, to);
        }

        AdminReportResponse unavail = getUnavailableReportResponse(normalizedType);
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_SOURCE_UNAVAILABLE",
                unavail.reason() != null ? unavail.reason() : "Report source is not available yet");
    }

    private AdminReportResponse generateBookingsSummaryReport(LocalDate from, LocalDate to, int page, int size) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);

        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }

        Criteria dateCrit = Criteria.where("createdAt")
                .gte(effectiveFrom.atStartOfDay().toInstant(ZoneOffset.UTC))
                .lt(effectiveTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));

        // Use Document.class to avoid deserialization failures with Booking.class records
        List<Document> docs;
        try {
            docs = mongoTemplate.find(Query.query(dateCrit), Document.class, "bookings");
        } catch (Exception e) {
            log.error("event=BOOKINGS_QUERY_FAILED cause={}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_ERROR",
                    "Failed to retrieve booking report data: " + e.getMessage());
        }

        Map<String, BookingDayAggregator> byDate = new TreeMap<>(Comparator.reverseOrder());
        for (Document doc : docs) {
            Instant createdAt = extractInstant(doc.get("createdAt"));
            if (createdAt != null) {
                String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(createdAt, ZoneOffset.UTC));
                byDate.computeIfAbsent(dateStr, BookingDayAggregator::new).addDoc(doc);
            }
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        long totalBookings = 0;
        long totalCompleted = 0;
        long totalCancelled = 0;
        BigDecimal totalBookingValue = BigDecimal.ZERO;
        BigDecimal totalCommission = BigDecimal.ZERO;
        boolean allCommissionAvailable = true;

        for (BookingDayAggregator agg : byDate.values()) {
            allRows.add(agg.toMap());
            totalBookings += agg.bookings;
            totalCompleted += agg.completed;
            totalCancelled += agg.cancelled;
            totalBookingValue = totalBookingValue.add(agg.bookingValue);
            if (agg.commissionAvailable) {
                totalCommission = totalCommission.add(agg.commission);
            } else {
                allCommissionAvailable = false;
            }
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalBookings", totalBookings);
        totals.put("totalCompleted", totalCompleted);
        totals.put("totalCancelled", totalCancelled);
        totals.put("totalBookingValue", totalBookingValue);
        totals.put("totalCommission", allCommissionAvailable ? totalCommission : null);
        totals.put("commissionAvailable", allCommissionAvailable);

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);

        List<Map<String, Object>> pageRows = allRows.subList(fromIndex, toIndex);

        return AdminReportResponse.available(
                "bookings-summary",
                "BookingService",
                pageRows,
                totals,
                validPage,
                validSize,
                totalElements,
                totalPages
        );
    }

    /** Safely extract an Instant from a MongoDB field that may be Date, Instant, Long or String. */
    private static Instant extractInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant inst) return inst;
        if (value instanceof Date d) return d.toInstant();
        if (value instanceof Number n) return Instant.ofEpochMilli(n.longValue());
        try {
            return Instant.parse(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /** Safely extract a BigDecimal from a MongoDB field. */
    private static BigDecimal extractBigDecimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal bd) return bd;
        if (value instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try {
            return new BigDecimal(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Builds the WP04 Search and AI dossier. aiMatchClicks and aiMatchConversionPct are
     * client-reported best-effort click activity divided by recorded AI recommendation
     * impressions; they are engagement proxies, not verified conversions.
     */
    private AdminReportResponse generateSearchAndAiReport(LocalDate from, LocalDate to, int page, int size) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }
        Criteria dateCrit = Criteria.where("createdAt")
                .gte(effectiveFrom.atStartOfDay().toInstant(ZoneOffset.UTC))
                .lt(effectiveTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        List<Document> docs;
        try {
            docs = mongoTemplate.find(Query.query(dateCrit), Document.class, "search_analytics");
        } catch (Exception e) {
            log.error("event=SEARCH_ANALYTICS_QUERY_FAILED cause={}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_ERROR",
                    "Failed to retrieve search analytics: " + e.getMessage());
        }

        Map<String, SearchQueryAggregator> byQuery = new LinkedHashMap<>();
        long totalSearches = 0;
        long zeroResultCount = 0;
        long aiRecommendationShown = 0;
        long aiMatchClicks = 0;

        for (Document doc : docs) {
            String type = String.valueOf(doc.get("type"));
            String queryTerm = normalizeQueryTerm(doc.get("query"));

            if ("AI_MATCH_CLICK".equals(type)) {
                byQuery.computeIfAbsent(queryTerm, SearchQueryAggregator::new).aiMatchClicks++;
                aiMatchClicks++;
                continue;
            }

            if (!"CLASSIC".equals(type) && !"AI_SEMANTIC".equals(type)) {
                continue;
            }

            SearchQueryAggregator agg = byQuery.computeIfAbsent(queryTerm, SearchQueryAggregator::new);
            agg.searchCount++;
            totalSearches++;

            Object total = doc.get("totalCount");
            if (total instanceof Number number && number.longValue() == 0) {
                agg.zeroResultCount++;
                zeroResultCount++;
            }

            Object category = doc.get("category");
            if (category != null && !category.toString().isBlank()) {
                agg.categoryCounts.merge(category.toString(), 1L, Long::sum);
            }

            if ("AI_SEMANTIC".equals(type) && isAiRecommendationShown(doc)) {
                agg.aiRecommendationShown++;
                aiRecommendationShown++;
            }
        }

        List<Map<String, Object>> allRows = byQuery.values().stream()
                .map(SearchQueryAggregator::toMap)
                .sorted(Comparator
                        .comparingLong((Map<String, Object> row) -> (Long) row.get("searchCount"))
                        .reversed()
                        .thenComparing(row -> String.valueOf(row.get("queryTerm"))))
                .toList();

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalSearches", totalSearches);
        totals.put("zeroResultCount", zeroResultCount);
        totals.put("zeroResultRatePct", percentage(zeroResultCount, totalSearches));
        totals.put("aiMatchClicks", aiMatchClicks);
        totals.put("aiMatchConversionPct", percentage(aiMatchClicks, aiRecommendationShown));

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);
        return AdminReportResponse.available(
                "search-and-ai", "WP04 Search and AI Module", allRows.subList(fromIndex, toIndex), totals,
                validPage, validSize, totalElements, totalPages);
    }

    private CsvExport exportSearchAndAiCsv(String actorId, LocalDate from, LocalDate to) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        AdminReportResponse report = generateSearchAndAiReport(
                effectiveFrom, effectiveTo, 0, Integer.MAX_VALUE);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Query Term,Searches,Zero Results,Top Matched Category,AI Recommendations Shown,AI Match Clicks\r\n");
        for (Map<String, Object> row : report.rows()) {
            sb.append(cell(text(row.get("queryTerm")))).append(',')
              .append(cell(text(row.get("searchCount")))).append(',')
              .append(cell(text(row.get("zeroResultCount")))).append(',')
              .append(cell(text(row.get("topMatchedCategory")))).append(',')
              .append(cell(text(row.get("aiRecommendationShown")))).append(',')
              .append(cell(text(row.get("aiMatchClickCount")))).append("\r\n");
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("search-and-ai-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=SEARCH_AI_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(bytes, filename, report.rows().size());
    }

    private static String normalizeQueryTerm(Object query) {
        return query == null || query.toString().isBlank() ? "(empty)" : query.toString();
    }

    private static boolean isAiRecommendationShown(Document doc) {
        Object shown = doc.get("aiRecommendationShown");
        if (shown instanceof Boolean value) {
            return value;
        }
        Object resultCount = doc.get("resultCount");
        return resultCount instanceof Number number && number.longValue() > 0;
    }

    private static double percentage(long numerator, long denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
                .doubleValue();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static final class SearchQueryAggregator {
        private final String queryTerm;
        private final Map<String, Long> categoryCounts = new LinkedHashMap<>();
        private long searchCount;
        private long zeroResultCount;
        private long aiRecommendationShown;
        private long aiMatchClicks;

        private SearchQueryAggregator(String queryTerm) {
            this.queryTerm = queryTerm;
        }

        private Map<String, Object> toMap() {
            String topMatchedCategory = categoryCounts.entrySet().stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("queryTerm", queryTerm);
            row.put("searchCount", searchCount);
            row.put("zeroResultCount", zeroResultCount);
            row.put("topMatchedCategory", topMatchedCategory);
            row.put("aiRecommendationShown", aiRecommendationShown);
            row.put("aiMatchClickCount", aiMatchClicks);
            return row;
        }
    }

    private CsvExport exportBookingsSummaryCsv(String actorId, LocalDate from, LocalDate to) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);

        AdminReportResponse report = generateBookingsSummaryReport(effectiveFrom, effectiveTo, 0, Integer.MAX_VALUE);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Date,Bookings,Completed,Cancelled,Booking Value,Commission\r\n");

        for (Map<String, Object> row : report.rows()) {
            Object commVal = row.get("commission");
            String commStr = commVal != null ? String.valueOf(commVal) : "Unavailable";
            sb.append(cell(String.valueOf(row.get("date")))).append(',')
              .append(cell(String.valueOf(row.get("bookings")))).append(',')
              .append(cell(String.valueOf(row.get("completed")))).append(',')
              .append(cell(String.valueOf(row.get("cancelled")))).append(',')
              .append(cell(String.valueOf(row.get("bookingValue")))).append(',')
              .append(cell(commStr)).append("\r\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("bookings-summary-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=BOOKINGS_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(bytes, filename, report.rows().size());
    }

    private AdminReportResponse generateDisputesReport(LocalDate from, LocalDate to, int page, int size) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);

        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }

        List<Dispute> disputes = fetchVisibleDisputes(effectiveFrom, effectiveTo);

        // Group by Date (YYYY-MM-DD)
        Map<String, DayAggregator> byDate = new TreeMap<>(Comparator.reverseOrder());
        for (Dispute d : disputes) {
            String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(d.getCreatedAt(), ZoneOffset.UTC));
            byDate.computeIfAbsent(dateStr, DayAggregator::new).add(d);
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        long totalOpened = 0;
        long totalResolved = 0;
        long totalUnderReview = 0;
        long totalFullRefund = 0;
        long totalPartialRefund = 0;
        long totalNoRefund = 0;
        double sumResolutionHours = 0;
        long countWithResolutionHours = 0;

        for (DayAggregator agg : byDate.values()) {
            Map<String, Object> row = agg.toMap();
            allRows.add(row);

            totalOpened += agg.opened;
            totalResolved += agg.resolved;
            totalUnderReview += agg.underReview;
            totalFullRefund += agg.fullRefund;
            totalPartialRefund += agg.partialRefund;
            totalNoRefund += agg.noRefund;
            if (agg.resolvedWithDurationCount > 0) {
                sumResolutionHours += agg.totalResolutionHours;
                countWithResolutionHours += agg.resolvedWithDurationCount;
            }
        }

        double overallAvgResolutionHours = countWithResolutionHours > 0
                ? Math.round((sumResolutionHours / countWithResolutionHours) * 10.0) / 10.0
                : 0.0;

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalOpened", totalOpened);
        totals.put("totalResolved", totalResolved);
        totals.put("totalUnderReview", totalUnderReview);
        totals.put("totalFullRefund", totalFullRefund);
        totals.put("totalPartialRefund", totalPartialRefund);
        totals.put("totalNoRefund", totalNoRefund);
        totals.put("avgResolutionHours", overallAvgResolutionHours);

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);

        List<Map<String, Object>> pageRows = allRows.subList(fromIndex, toIndex);

        return AdminReportResponse.available(
                "disputes",
                "DisputeService",
                pageRows,
                totals,
                validPage,
                validSize,
                totalElements,
                totalPages
        );
    }

    private CsvExport exportDisputesCsv(String actorId, LocalDate from, LocalDate to) {
        AdminReportResponse report = generateDisputesReport(from, to, 0, 10000);

        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Date,Opened,Resolved,Under Review,Full Refund,Partial Refund,No Refund,Avg Resolution Time (Hours)\r\n");

        for (Map<String, Object> r : report.rows()) {
            sb.append(cell(String.valueOf(r.get("date")))).append(',')
                    .append(cell(String.valueOf(r.get("opened")))).append(',')
                    .append(cell(String.valueOf(r.get("resolved")))).append(',')
                    .append(cell(String.valueOf(r.get("underReview")))).append(',')
                    .append(cell(String.valueOf(r.get("fullRefund")))).append(',')
                    .append(cell(String.valueOf(r.get("partialRefund")))).append(',')
                    .append(cell(String.valueOf(r.get("noRefund")))).append(',')
                    .append(cell(String.valueOf(r.get("avgResolutionHours"))))
                    .append("\r\n");
        }

        Map<String, Object> totals = report.totals();
        sb.append("Total,")
                .append(cell(String.valueOf(totals.get("totalOpened")))).append(',')
                .append(cell(String.valueOf(totals.get("totalResolved")))).append(',')
                .append(cell(String.valueOf(totals.get("totalUnderReview")))).append(',')
                .append(cell(String.valueOf(totals.get("totalFullRefund")))).append(',')
                .append(cell(String.valueOf(totals.get("totalPartialRefund")))).append(',')
                .append(cell(String.valueOf(totals.get("totalNoRefund")))).append(',')
                .append(cell(String.valueOf(totals.get("avgResolutionHours"))))
                .append("\r\n");

        String filename = "disputes-report-" + LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_LOCAL_DATE) + ".csv";

        log.info("event=DISPUTES_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(sb.toString().getBytes(StandardCharsets.UTF_8), filename, report.rows().size());
    }

    private List<Dispute> fetchVisibleDisputes(LocalDate from, LocalDate to) {
        Criteria criteria = Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING);
        Criteria dateCrit = Criteria.where("createdAt");
        if (from != null) {
            dateCrit = dateCrit.gte(from.atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        if (to != null) {
            dateCrit = dateCrit.lt(to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }

        Query query = Query.query(new Criteria().andOperator(criteria, dateCrit));
        return mongoTemplate.find(query, Dispute.class);
    }

    // ---------------------------------------------------------------- WP08 Reviews facade-backed reports

    /** First instant of {@code date} in Asia/Colombo. */
    private static Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(COLOMBO_ZONE).toInstant();
    }

    /**
     * Provider-performance report — the real "rating shift" per provider (WP08 ReviewRatingFacade). The shift is the
     * change in average published-review rating between the selected period {@code [from, to]} and the immediately
     * preceding window of the same length, both in Asia/Colombo. Only real facade numbers are used: when a provider has
     * no published reviews in a period its rating is shown blank and no shift is computed (never a fabricated 0.0).
     */
    private AdminReportResponse generateProviderPerformanceReport(LocalDate from, LocalDate to, int page, int size) {
        if (ratingFacade.isEmpty()) {
            return getUnavailableReportResponse("provider-performance");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }

        long days = ChronoUnit.DAYS.between(effectiveFrom, effectiveTo) + 1;
        Instant currentFrom = startOfDay(effectiveFrom);
        Instant currentTo = startOfDay(effectiveTo.plusDays(1));
        Instant previousFrom = startOfDay(effectiveFrom.minusDays(days));
        Instant previousTo = currentFrom; // previous window ends where the current one begins

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;

        long totalElements = mongoTemplate.count(new Query(), ProviderProfile.class);
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt", "_id"))
                .skip((long) validPage * validSize).limit(validSize);
        List<ProviderProfile> profiles = mongoTemplate.find(query, ProviderProfile.class);

        List<String> providerIds = new ArrayList<>();
        for (ProviderProfile p : profiles) {
            String id = p.getUserId() != null ? p.getUserId() : p.getId();
            if (id != null && !id.isBlank()) {
                providerIds.add(id);
            }
        }

        Map<String, RatingAggregate> current;
        Map<String, RatingAggregate> previous;
        try {
            current = ratingFacade.get().getProviderRatingsBetween(providerIds, currentFrom, currentTo);
            previous = ratingFacade.get().getProviderRatingsBetween(providerIds, previousFrom, previousTo);
        } catch (Exception e) {
            log.error("event=PROVIDER_PERFORMANCE_RATING_FETCH_FAILED cause={}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_SOURCE_UNAVAILABLE",
                    "Failed to retrieve provider rating data: " + e.getMessage());
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        double sumShift = 0;
        long shiftCount = 0;
        for (ProviderProfile p : profiles) {
            String id = p.getUserId() != null ? p.getUserId() : p.getId();
            String name = (p.getDisplayName() != null && !p.getDisplayName().isBlank()) ? p.getDisplayName() : id;
            RatingAggregate cur = current.get(id);
            RatingAggregate prev = previous.get(id);
            long curCount = cur != null ? cur.ratingCount() : 0L;
            long prevCount = prev != null ? prev.ratingCount() : 0L;
            Double curAvg = curCount > 0 ? cur.ratingAvg() : null;
            Double prevAvg = prevCount > 0 ? prev.ratingAvg() : null;
            Double shift = (curCount > 0 && prevCount > 0)
                    ? Math.round((cur.ratingAvg() - prev.ratingAvg()) * 10.0) / 10.0
                    : null;
            if (shift != null) {
                sumShift += shift;
                shiftCount++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("providerId", id);
            row.put("name", name);
            row.put("currentRating", curAvg);
            row.put("currentReviews", curCount);
            row.put("previousRating", prevAvg);
            row.put("previousReviews", prevCount);
            row.put("ratingShift", shift);
            rows.add(row);
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("providers", totalElements);
        totals.put("providersOnPage", rows.size());
        totals.put("currentPeriod", effectiveFrom + " to " + effectiveTo);
        totals.put("previousPeriod", effectiveFrom.minusDays(days) + " to " + effectiveFrom.minusDays(1));
        totals.put("currentPageAverageRatingShift", shiftCount > 0 ? Math.round((sumShift / shiftCount) * 10.0) / 10.0 : null);
        totals.put("averageRatingShiftScope", "CURRENT_PAGE");

        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        return AdminReportResponse.available("provider-performance", "ReviewRatingFacade", rows, totals,
                validPage, validSize, totalElements, totalPages);
    }

    /**
     * Moderation report — the real review-flag section (WP08 ReviewRatingFacade): user reports by reason, automated
     * holds by flag and the number of reviews a moderator removed, all raised in {@code [from, to]} (Asia/Colombo).
     * Every enum bucket is present (0 when none); no numbers are fabricated.
     */
    private AdminReportResponse generateModerationReport(LocalDate from, LocalDate to, int page, int size) {
        if (ratingFacade.isEmpty()) {
            return getUnavailableReportResponse("moderation");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }
        Instant fromInstant = startOfDay(effectiveFrom);
        Instant toInstant = startOfDay(effectiveTo.plusDays(1));

        ReviewFlagCounts counts;
        try {
            counts = ratingFacade.get().countReviewFlagsBetween(fromInstant, toInstant);
        } catch (Exception e) {
            log.error("event=MODERATION_REVIEW_FLAGS_FETCH_FAILED cause={}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_SOURCE_UNAVAILABLE",
                    "Failed to retrieve review flag data: " + e.getMessage());
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        long totalUserReports = 0;
        for (ReportReason reason : ReportReason.values()) {
            long count = counts.reportsByReason().getOrDefault(reason, 0L);
            totalUserReports += count;
            allRows.add(flagRow("User report", reason.name(), count));
        }
        long totalAutomatedHolds = 0;
        for (ModerationFlag flag : ModerationFlag.values()) {
            long count = counts.automatedHoldsByFlag().getOrDefault(flag, 0L);
            totalAutomatedHolds += count;
            allRows.add(flagRow("Automated hold", flag.name(), count));
        }
        allRows.add(flagRow("Removed", "REMOVED_REVIEWS", counts.removedReviews()));

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalUserReports", totalUserReports);
        totals.put("totalAutomatedHolds", totalAutomatedHolds);
        totals.put("removedReviews", counts.removedReviews());
        totals.put("period", effectiveFrom + " to " + effectiveTo);

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);
        return AdminReportResponse.available("moderation", "ReviewRatingFacade",
                allRows.subList(fromIndex, toIndex), totals, validPage, validSize, totalElements, totalPages);
    }

    private static Map<String, Object> flagRow(String category, String type, long count) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("category", category);
        row.put("type", type);
        row.put("count", count);
        return row;
    }

    private CsvExport exportProviderPerformanceCsv(String actorId, LocalDate from, LocalDate to) {
        AdminReportResponse report = generateProviderPerformanceReport(from, to, 0, Integer.MAX_VALUE);
        requireAvailable(report);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Provider ID,Name,Current Rating,Current Reviews,Previous Rating,Previous Reviews,Rating Shift\r\n");
        for (Map<String, Object> row : report.rows()) {
            sb.append(cell(str(row.get("providerId")))).append(',')
              .append(cell(str(row.get("name")))).append(',')
              .append(cell(str(row.get("currentRating")))).append(',')
              .append(cell(str(row.get("currentReviews")))).append(',')
              .append(cell(str(row.get("previousRating")))).append(',')
              .append(cell(str(row.get("previousReviews")))).append(',')
              .append(cell(str(row.get("ratingShift")))).append("\r\n");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        String filename = String.format("provider-performance-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=PROVIDER_PERFORMANCE_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(sb.toString().getBytes(StandardCharsets.UTF_8), filename, report.rows().size());
    }

    private CsvExport exportModerationCsv(String actorId, LocalDate from, LocalDate to) {
        AdminReportResponse report = generateModerationReport(from, to, 0, Integer.MAX_VALUE);
        requireAvailable(report);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Category,Type,Count\r\n");
        for (Map<String, Object> row : report.rows()) {
            sb.append(cell(str(row.get("category")))).append(',')
              .append(cell(str(row.get("type")))).append(',')
              .append(cell(str(row.get("count")))).append("\r\n");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        String filename = String.format("moderation-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=MODERATION_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(sb.toString().getBytes(StandardCharsets.UTF_8), filename, report.rows().size());
    }

    // ---------------------------------------------------------------- WP03 Catalog + WP07 revenue-backed report

    /**
     * Category-performance report. The category structure (every root and subcategory, active and inactive) comes from
     * the real WP03 {@link CategoryService#getAllCategoriesForAdmin()}, so deactivated categories are never dropped from
     * historical reports. Revenue per category is combined in from the real WP07
     * {@link FinancialReportingFacade#getCategoryFinancialPerformanceSummaries} aggregation, keyed by exact category id.
     *
     * <p>The report is available whenever WP03 is wired (the catalog is the backbone). Each row carries
     * {@code revenueAvailable}: it is {@code false} only where WP07 revenue-by-category is not available (the WP07
     * facade is not wired). A category that simply had no captured payments in the window reports zero revenue, which is
     * a real figure, not an unavailable one.
     */
    private AdminReportResponse generateCategoryPerformanceReport(LocalDate from, LocalDate to, int page, int size) {
        if (categoryService.isEmpty()) {
            return getUnavailableReportResponse("category-performance");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }
        Instant fromInstant = startOfDay(effectiveFrom);
        Instant toInstant = startOfDay(effectiveTo.plusDays(1));

        List<CategoryTreeResponse> trees;
        try {
            trees = categoryService.get().getAllCategoriesForAdmin();
        } catch (Exception e) {
            log.error("event=CATEGORY_PERFORMANCE_CATALOG_FETCH_FAILED cause={}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_SOURCE_UNAVAILABLE",
                    "Failed to retrieve category catalog data: " + e.getMessage());
        }
        if (trees == null) {
            trees = List.of();
        }

        // WP07 revenue per category, keyed by exact categoryId. Absent facade => revenue not available at all.
        boolean revenueAvailable = financialReportingFacade.isPresent();
        Map<String, CategoryFinancialPerformanceSummary> revenueById = new HashMap<>();
        if (revenueAvailable) {
            try {
                for (CategoryFinancialPerformanceSummary s :
                        financialReportingFacade.get().getCategoryFinancialPerformanceSummaries(fromInstant, toInstant)) {
                    if (s.categoryId() != null) {
                        revenueById.put(s.categoryId(), s);
                    }
                }
            } catch (Exception e) {
                log.warn("event=CATEGORY_PERFORMANCE_REVENUE_FETCH_FAILED cause={} — returning catalog rows with revenueAvailable=false",
                        e.getMessage());
                revenueAvailable = false;
                revenueById.clear();
            }
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalNet = BigDecimal.ZERO;
        BigDecimal totalRefunds = BigDecimal.ZERO;
        BigDecimal totalCommission = BigDecimal.ZERO;
        long totalPayments = 0;
        long totalCategories = 0;

        for (CategoryTreeResponse root : trees) {
            if (root == null) {
                continue;
            }
            CategoryRevenueTotals rootTotals = addCategoryRow(allRows, root.id(), root.name(), root.slug(), null,
                    root.commissionRate(), root.active(), revenueAvailable, revenueById);
            totalGross = totalGross.add(rootTotals.gross);
            totalNet = totalNet.add(rootTotals.net);
            totalRefunds = totalRefunds.add(rootTotals.refunds);
            totalCommission = totalCommission.add(rootTotals.commission);
            totalPayments += rootTotals.payments;
            totalCategories++;

            if (root.subcategories() != null) {
                for (CategoryResponse sub : root.subcategories()) {
                    if (sub == null) {
                        continue;
                    }
                    String parentId = sub.parentId() != null ? sub.parentId() : root.id();
                    CategoryRevenueTotals subTotals = addCategoryRow(allRows, sub.id(), sub.name(), sub.slug(), parentId,
                            sub.commissionRate(), sub.active(), revenueAvailable, revenueById);
                    totalGross = totalGross.add(subTotals.gross);
                    totalNet = totalNet.add(subTotals.net);
                    totalRefunds = totalRefunds.add(subTotals.refunds);
                    totalCommission = totalCommission.add(subTotals.commission);
                    totalPayments += subTotals.payments;
                    totalCategories++;
                }
            }
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalCategories", totalCategories);
        totals.put("period", effectiveFrom + " to " + effectiveTo);
        totals.put("revenueAvailable", revenueAvailable);
        if (revenueAvailable) {
            totals.put("grossRevenue", totalGross);
            totals.put("netRevenue", totalNet);
            totals.put("refundVolume", totalRefunds);
            totals.put("capturedCommission", totalCommission);
            totals.put("capturedPayments", totalPayments);
            totals.put("currency", "LKR");
        } else {
            totals.put("grossRevenue", null);
            totals.put("netRevenue", null);
            totals.put("refundVolume", null);
            totals.put("capturedCommission", null);
            totals.put("capturedPayments", null);
        }

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);
        return AdminReportResponse.available("category-performance",
                "WP03 CategoryService + WP07 FinancialReportingFacade",
                allRows.subList(fromIndex, toIndex), totals, validPage, validSize, totalElements, totalPages);
    }

    /** Small carrier for a single category's revenue contribution to the report totals. */
    private static final class CategoryRevenueTotals {
        private final BigDecimal gross;
        private final BigDecimal net;
        private final BigDecimal refunds;
        private final BigDecimal commission;
        private final long payments;

        private CategoryRevenueTotals(BigDecimal gross, BigDecimal net, BigDecimal refunds,
                                      BigDecimal commission, long payments) {
            this.gross = gross;
            this.net = net;
            this.refunds = refunds;
            this.commission = commission;
            this.payments = payments;
        }
    }

    /**
     * Build one report row for a category node and return its revenue contribution. The WP03 fields are always
     * populated; the WP07 revenue fields are present only when revenue is available, zero-filled when the category had
     * no captured payments in the window.
     */
    private CategoryRevenueTotals addCategoryRow(List<Map<String, Object>> rows, String id, String name, String slug,
                                                 String parentId, BigDecimal commissionRate, boolean active,
                                                 boolean revenueAvailable,
                                                 Map<String, CategoryFinancialPerformanceSummary> revenueById) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("categoryId", id);
        row.put("name", name);
        row.put("slug", slug);
        row.put("parentId", parentId);
        row.put("level", parentId == null ? "root" : "sub");
        row.put("commissionRate", commissionRate);
        row.put("active", active);

        if (!revenueAvailable) {
            row.put("revenueAvailable", false);
            row.put("grossRevenue", null);
            row.put("netRevenue", null);
            row.put("refundVolume", null);
            row.put("capturedCommission", null);
            row.put("capturedPayments", null);
            row.put("currency", null);
            rows.add(row);
            return new CategoryRevenueTotals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0L);
        }

        CategoryFinancialPerformanceSummary s = id != null ? revenueById.get(id) : null;
        BigDecimal gross = s != null ? s.grossVolume() : BigDecimal.ZERO;
        BigDecimal net = s != null ? s.netVolume() : BigDecimal.ZERO;
        BigDecimal refunds = s != null ? s.refundVolume() : BigDecimal.ZERO;
        BigDecimal commission = s != null ? s.capturedCommission() : BigDecimal.ZERO;
        long payments = s != null ? s.capturedPaymentCount() : 0L;
        String currency = s != null && s.currency() != null ? s.currency() : "LKR";

        row.put("revenueAvailable", true);
        row.put("grossRevenue", gross);
        row.put("netRevenue", net);
        row.put("refundVolume", refunds);
        row.put("capturedCommission", commission);
        row.put("capturedPayments", payments);
        row.put("currency", currency);
        rows.add(row);
        return new CategoryRevenueTotals(gross, net, refunds, commission, payments);
    }

    private CsvExport exportCategoryPerformanceCsv(String actorId, LocalDate from, LocalDate to) {
        AdminReportResponse report = generateCategoryPerformanceReport(from, to, 0, Integer.MAX_VALUE);
        requireAvailable(report);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Category ID,Name,Slug,Parent ID,Level,Commission Rate,Active,"
                + "Gross Revenue,Net Revenue,Refund Volume,Captured Commission,Captured Payments,Currency\r\n");
        for (Map<String, Object> row : report.rows()) {
            boolean revAvail = Boolean.TRUE.equals(row.get("revenueAvailable"));
            sb.append(cell(str(row.get("categoryId")))).append(',')
              .append(cell(str(row.get("name")))).append(',')
              .append(cell(str(row.get("slug")))).append(',')
              .append(cell(str(row.get("parentId")))).append(',')
              .append(cell(str(row.get("level")))).append(',')
              .append(cell(str(row.get("commissionRate")))).append(',')
              .append(cell(str(row.get("active")))).append(',')
              .append(cell(revAvail ? str(row.get("grossRevenue")) : "Unavailable")).append(',')
              .append(cell(revAvail ? str(row.get("netRevenue")) : "Unavailable")).append(',')
              .append(cell(revAvail ? str(row.get("refundVolume")) : "Unavailable")).append(',')
              .append(cell(revAvail ? str(row.get("capturedCommission")) : "Unavailable")).append(',')
              .append(cell(revAvail ? str(row.get("capturedPayments")) : "Unavailable")).append(',')
              .append(cell(str(row.get("currency")))).append("\r\n");
        }
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), COLOMBO_ZONE);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        String filename = String.format("category-performance-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=CATEGORY_PERFORMANCE_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(sb.toString().getBytes(StandardCharsets.UTF_8), filename, report.rows().size());
    }

    private static void requireAvailable(AdminReportResponse report) {
        if (!report.available()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_SOURCE_UNAVAILABLE",
                    report.reason() != null ? report.reason() : "Report source is not available yet");
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static AdminReportResponse getUnavailableReportResponse(String type) {
        return switch (type) {
            case "bookings-summary", "bookings" -> AdminReportResponse.unavailable(
                    "bookings-summary", "WP05 Booking System", "Bookings summary report connects once WP05 Booking integration is available");
            case "transactions" -> AdminReportResponse.unavailable(
                    "transactions", "WP07 Payment Gateway", "Transactions report connects once WP07 Payments integration is available");
            case "payouts" -> AdminReportResponse.unavailable(
                    "payouts", "WP07 Payment Gateway", "Payouts report connects once WP07 Payments integration is available");
            case "categories", "category-performance" -> AdminReportResponse.unavailable(
                    "category-performance", "WP03 Catalog Module / WP07 Payment Gateway", "Category performance report connects once WP03 Catalog and WP07 Payments integrations are available");
            case "provider-performance" -> AdminReportResponse.unavailable(
                    "provider-performance", "WP05 Booking System / WP08 Reviews", "Provider performance report connects once WP05 Booking and WP08 Reviews integrations are available");
            case "moderation" -> AdminReportResponse.unavailable(
                    "moderation", "WP06 Messaging / WP08 Reviews", "Moderation report connects once WP06 Messaging and WP08 Reviews integrations are available");
            case "search-and-ai", "search-ai", "search_and_ai" -> AdminReportResponse.unavailable(
                    "search-and-ai", "WP04 Search and AI Module", "Search and AI report connects once WP04 Search integration is available");
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_REPORT_TYPE", "Unknown report type: " + type);
        };
    }

    private static String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "REPORT_TYPE_REQUIRED", "Report type is required");
        }
        return type.strip().toLowerCase(Locale.ROOT);
    }

    /** One CSV cell, safe against formula injection (RFC 4180). */
    static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    private static class DayAggregator {
        final String date;
        long opened = 0;
        long resolved = 0;
        long underReview = 0;
        long fullRefund = 0;
        long partialRefund = 0;
        long noRefund = 0;
        double totalResolutionHours = 0;
        long resolvedWithDurationCount = 0;

        DayAggregator(String date) {
            this.date = date;
        }

        void add(Dispute d) {
            opened++;
            DisputeStatus status = d.getStatus();
            if (status == DisputeStatus.RESOLVED || status == DisputeStatus.RESOLVED_FINAL || status == DisputeStatus.CLOSED) {
                resolved++;
                DisputeDecision dec = d.getFinalDecision() != null ? d.getFinalDecision() : d.getDecision();
                if (dec != null && dec.getAction() != null) {
                    ResolutionAction action = dec.getAction();
                    if (action == ResolutionAction.REFUND_FULL) fullRefund++;
                    else if (action == ResolutionAction.REFUND_PARTIAL) partialRefund++;
                    else if (action == ResolutionAction.RELEASE_TO_PROVIDER) noRefund++;
                }

                Instant end = d.getFinalizedAt() != null ? d.getFinalizedAt()
                        : (dec != null && dec.getDecidedAt() != null ? dec.getDecidedAt() : null);
                if (end != null && d.getCreatedAt() != null && !end.isBefore(d.getCreatedAt())) {
                    double hours = Duration.between(d.getCreatedAt(), end).toMinutes() / 60.0;
                    totalResolutionHours += hours;
                    resolvedWithDurationCount++;
                }
            } else {
                underReview++;
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("opened", opened);
            map.put("resolved", resolved);
            map.put("underReview", underReview);
            map.put("fullRefund", fullRefund);
            map.put("partialRefund", partialRefund);
            map.put("noRefund", noRefund);
            double avgHours = resolvedWithDurationCount > 0
                    ? Math.round((totalResolutionHours / resolvedWithDurationCount) * 10.0) / 10.0
                    : 0.0;
            map.put("avgResolutionHours", avgHours);
            return map;
        }
    }

    private static class BookingDayAggregator {
        final String date;
        long bookings = 0;
        long completed = 0;
        long cancelled = 0;
        BigDecimal bookingValue = BigDecimal.ZERO;
        BigDecimal commission = BigDecimal.ZERO;
        boolean commissionAvailable = true;

        BookingDayAggregator(String date) {
            this.date = date;
        }

        /** Aggregate from a raw BSON Document to avoid deserialization issues with Booking.class. */
        void addDoc(Document doc) {
            bookings++;
            String status = doc.getString("status");
            if ("COMPLETED".equals(status)) {
                completed++;
                // Legitimate booking value is only earned and settled on completed bookings
                Object priceSnapshotObj = doc.get("priceSnapshot");
                if (priceSnapshotObj instanceof Document ps) {
                    BigDecimal price = extractBigDecimal(ps.get("totalPrice"));
                    if (price != null) {
                        bookingValue = bookingValue.add(price);
                        BigDecimal rate = extractBigDecimal(ps.get("commissionRate"));
                        if (rate != null) {
                            BigDecimal comm = price.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                            commission = commission.add(comm);
                        } else {
                            // Missing authoritative commission rate from WP07 -> do not assume 15%
                            commissionAvailable = false;
                        }
                    }
                }
            } else if ("CANCELLED_BY_CUSTOMER".equals(status) || "CANCELLED_BY_PROVIDER".equals(status)) {
                cancelled++;
                // Unpaid / cancelled bookings do not earn platform commission
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("bookings", bookings);
            map.put("completed", completed);
            map.put("cancelled", cancelled);
            map.put("bookingValue", bookingValue);
            map.put("commission", commissionAvailable ? commission : null);
            map.put("commissionAvailable", commissionAvailable);
            return map;
        }
    }

    private static final int REPORT_SOURCE_PAGE_SIZE = 500;

    private AdminReportResponse generateTransactionsReport(LocalDate from, LocalDate to, int page, int size) {
        if (financialReportingFacade.isEmpty()) {
            return getUnavailableReportResponse("transactions");
        }

        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }

        Instant fromInst = effectiveFrom.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toInst = effectiveTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Map<String, TransactionDayAggregator> byDate = new TreeMap<>(Comparator.reverseOrder());
        AdminTransactionReportResponse firstPage;
        try {
            firstPage = financialReportingFacade.get().getTransactionReport(fromInst, toInst, 0, REPORT_SOURCE_PAGE_SIZE);
        } catch (RuntimeException ex) {
            log.warn("event=ADMIN_TRANSACTIONS_REPORT_FAILED cause={}", ex.getMessage());
            return AdminReportResponse.unavailable(
                    "transactions",
                    "WP07 Payment Gateway",
                    "Transactions report data is temporarily unavailable");
        }

        if (firstPage == null || firstPage.rows() == null) {
            log.warn("event=ADMIN_TRANSACTIONS_REPORT_NULL_RESPONSE");
            return AdminReportResponse.unavailable(
                    "transactions",
                    "WP07 Payment Gateway",
                    "Transactions report returned an empty/invalid response from WP07");
        }

        long fetchedCount = 0;
        for (AdminTransactionReportRow row : firstPage.rows()) {
            fetchedCount++;
            if (row != null && row.createdAt() != null) {
                String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(row.createdAt(), ZoneOffset.UTC));
                byDate.computeIfAbsent(dateStr, TransactionDayAggregator::new).addRow(row);
            }
        }

        long totalSourcePages = firstPage.totalPages();
        for (int p = 1; p < totalSourcePages; p++) {
            AdminTransactionReportResponse nextPage;
            try {
                nextPage = financialReportingFacade.get().getTransactionReport(fromInst, toInst, p, REPORT_SOURCE_PAGE_SIZE);
            } catch (RuntimeException ex) {
                log.warn("event=ADMIN_TRANSACTIONS_REPORT_PAGE_FAILED page={} cause={}", p, ex.getMessage());
                return AdminReportResponse.unavailable(
                        "transactions",
                        "WP07 Payment Gateway",
                        "Transactions report retrieval was incomplete");
            }
            if (nextPage == null || nextPage.rows() == null) {
                log.warn("event=ADMIN_TRANSACTIONS_REPORT_PAGE_NULL page={}", p);
                return AdminReportResponse.unavailable(
                        "transactions",
                        "WP07 Payment Gateway",
                        "Transactions report retrieval was incomplete");
            }
            for (AdminTransactionReportRow row : nextPage.rows()) {
                fetchedCount++;
                if (row != null && row.createdAt() != null) {
                    String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(row.createdAt(), ZoneOffset.UTC));
                    byDate.computeIfAbsent(dateStr, TransactionDayAggregator::new).addRow(row);
                }
            }
        }

        if (fetchedCount < firstPage.totalElements()) {
            log.warn("event=ADMIN_TRANSACTIONS_REPORT_INCOMPLETE fetched={} expected={}", fetchedCount, firstPage.totalElements());
            return AdminReportResponse.unavailable(
                    "transactions",
                    "WP07 Payment Gateway",
                    "Transactions report retrieval was incomplete");
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        long summedTransactions = 0;
        long totalPaid = 0;
        long totalRefunded = 0;
        BigDecimal summedGrossAmount = BigDecimal.ZERO;
        BigDecimal summedCommission = BigDecimal.ZERO;
        BigDecimal summedRefundedAmount = BigDecimal.ZERO;

        for (TransactionDayAggregator agg : byDate.values()) {
            allRows.add(agg.toMap());
            summedTransactions += agg.transactions;
            totalPaid += agg.paid;
            totalRefunded += agg.refunded;
            summedGrossAmount = summedGrossAmount.add(agg.grossAmount);
            summedCommission = summedCommission.add(agg.commission);
            summedRefundedAmount = summedRefundedAmount.add(agg.refundedAmount);
        }

        com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportSummary summary = firstPage.summary();
        long totalTransactions = summary != null ? summary.totalTransactions() : summedTransactions;
        BigDecimal totalGrossAmount = (summary != null && summary.grossVolume() != null)
                ? summary.grossVolume() : summedGrossAmount;
        BigDecimal totalCommission = (summary != null && summary.totalPlatformCommissionCaptured() != null)
                ? summary.totalPlatformCommissionCaptured() : summedCommission;
        BigDecimal totalRefundedAmount = (summary != null && summary.refundVolume() != null)
                ? summary.refundVolume() : summedRefundedAmount;

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalTransactions", totalTransactions);
        totals.put("totalPaid", totalPaid);
        totals.put("totalRefunded", totalRefunded);
        totals.put("totalGrossAmount", totalGrossAmount);
        totals.put("totalCommission", totalCommission);
        totals.put("totalRefundedAmount", totalRefundedAmount);

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);

        return AdminReportResponse.available(
                "transactions",
                "WP07 Payment Gateway",
                allRows.subList(fromIndex, toIndex),
                totals,
                validPage,
                validSize,
                totalElements,
                totalPages
        );
    }

    private CsvExport exportTransactionsCsv(String actorId, LocalDate from, LocalDate to) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);

        AdminReportResponse report = generateTransactionsReport(effectiveFrom, effectiveTo, 0, Integer.MAX_VALUE);
        requireAvailable(report);

        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Date,Transactions,Paid,Refunded,Gross Volume,Commission,Refunded Amount\r\n");

        for (Map<String, Object> row : report.rows()) {
            sb.append(cell(str(row.get("date")))).append(',')
              .append(cell(str(row.get("transactions")))).append(',')
              .append(cell(str(row.get("paid")))).append(',')
              .append(cell(str(row.get("refunded")))).append(',')
              .append(cell(str(row.get("grossAmount")))).append(',')
              .append(cell(str(row.get("commission")))).append(',')
              .append(cell(str(row.get("refundedAmount")))).append("\r\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("transactions-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=TRANSACTIONS_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(bytes, filename, report.rows().size());
    }

    private AdminReportResponse generatePayoutsReport(LocalDate from, LocalDate to, int page, int size) {
        if (financialReportingFacade.isEmpty()) {
            return getUnavailableReportResponse("payouts");
        }

        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from date must not be after to date");
        }

        Instant fromInst = effectiveFrom.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toInst = effectiveTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Map<String, PayoutDayAggregator> byDate = new TreeMap<>(Comparator.reverseOrder());
        AdminPayoutReportResponse firstPage = null;
        boolean primaryThrew = false;
        try {
            firstPage = financialReportingFacade.get().getPayoutReport(fromInst, toInst, 0, REPORT_SOURCE_PAGE_SIZE);
        } catch (RuntimeException ex) {
            primaryThrew = true;
            log.warn("event=ADMIN_PAYOUTS_REPORT_FAILED cause={} — falling back to mongo payouts query",
                    ex.getMessage());
        }

        if (!primaryThrew) {
            if (firstPage == null || firstPage.content() == null) {
                log.warn("event=ADMIN_PAYOUTS_REPORT_NULL_RESPONSE");
                return AdminReportResponse.unavailable(
                        "payouts",
                        "WP07 Payment Gateway",
                        "Payouts report returned an empty/invalid response from WP07");
            }

            long fetchedCount = 0;
            for (AdminPayoutReportRow row : firstPage.content()) {
                fetchedCount++;
                if (row != null && row.createdAt() != null) {
                    String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(row.createdAt(), ZoneOffset.UTC));
                    byDate.computeIfAbsent(dateStr, PayoutDayAggregator::new).addRow(row);
                }
            }

            long totalSourcePages = firstPage.totalPages();
            for (int p = 1; p < totalSourcePages; p++) {
                AdminPayoutReportResponse nextPage;
                try {
                    nextPage = financialReportingFacade.get().getPayoutReport(fromInst, toInst, p, REPORT_SOURCE_PAGE_SIZE);
                } catch (RuntimeException ex) {
                    log.warn("event=ADMIN_PAYOUTS_REPORT_PAGE_FAILED page={} cause={}", p, ex.getMessage());
                    return AdminReportResponse.unavailable(
                            "payouts",
                            "WP07 Payment Gateway",
                            "Payouts report retrieval was incomplete");
                }
                if (nextPage == null || nextPage.content() == null) {
                    log.warn("event=ADMIN_PAYOUTS_REPORT_PAGE_NULL page={}", p);
                    return AdminReportResponse.unavailable(
                            "payouts",
                            "WP07 Payment Gateway",
                            "Payouts report retrieval was incomplete");
                }
                for (AdminPayoutReportRow row : nextPage.content()) {
                    fetchedCount++;
                    if (row != null && row.createdAt() != null) {
                        String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(row.createdAt(), ZoneOffset.UTC));
                        byDate.computeIfAbsent(dateStr, PayoutDayAggregator::new).addRow(row);
                    }
                }
            }

            if (fetchedCount < firstPage.totalElements()) {
                log.warn("event=ADMIN_PAYOUTS_REPORT_INCOMPLETE fetched={} expected={}", fetchedCount, firstPage.totalElements());
                return AdminReportResponse.unavailable(
                        "payouts",
                        "WP07 Payment Gateway",
                        "Payouts report retrieval was incomplete");
            }
        } else {
            if (mongoTemplate == null) {
                return AdminReportResponse.unavailable(
                        "payouts",
                        "WP07 Payment Gateway",
                        "Payouts report data is temporarily unavailable");
            }
            try {
                Criteria dateCrit = Criteria.where("createdAt").gte(fromInst).lt(toInst);
                List<Document> docs = mongoTemplate.find(Query.query(dateCrit), Document.class, "payouts");
                if (docs == null) {
                    return AdminReportResponse.unavailable(
                            "payouts",
                            "WP07 Payment Gateway",
                            "Payouts report data is temporarily unavailable");
                }
                for (Document doc : docs) {
                    Instant createdAt = extractInstant(doc.get("createdAt"));
                    if (createdAt != null) {
                        String dateStr = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.ofInstant(createdAt, ZoneOffset.UTC));
                        byDate.computeIfAbsent(dateStr, PayoutDayAggregator::new).addDoc(doc);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("event=ADMIN_PAYOUTS_FALLBACK_FAILED cause={}", ex.getMessage());
                return AdminReportResponse.unavailable(
                        "payouts",
                        "WP07 Payment Gateway",
                        "Payouts report data is temporarily unavailable");
            }
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        long totalPayouts = 0;
        long totalPaid = 0;
        long totalPending = 0;
        long totalFailed = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal totalPaidAmount = BigDecimal.ZERO;

        for (PayoutDayAggregator agg : byDate.values()) {
            allRows.add(agg.toMap());
            totalPayouts += agg.payouts;
            totalPaid += agg.paid;
            totalPending += agg.pending;
            totalFailed += agg.failed;
            totalAmount = totalAmount.add(agg.totalAmount);
            totalPaidAmount = totalPaidAmount.add(agg.paidAmount);
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("totalPayouts", totalPayouts);
        totals.put("totalPaid", totalPaid);
        totals.put("totalPending", totalPending);
        totals.put("totalFailed", totalFailed);
        totals.put("totalAmount", totalAmount);
        totals.put("totalPaidAmount", totalPaidAmount);

        int validPage = Math.max(0, page);
        int validSize = size > 0 ? size : 20;
        int totalElements = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalElements / validSize));
        int fromIndex = Math.min(validPage * validSize, totalElements);
        int toIndex = Math.min(fromIndex + validSize, totalElements);

        return AdminReportResponse.available(
                "payouts",
                "WP07 Payment Gateway",
                allRows.subList(fromIndex, toIndex),
                totals,
                validPage,
                validSize,
                totalElements,
                totalPages
        );
    }

    private CsvExport exportPayoutsCsv(String actorId, LocalDate from, LocalDate to) {
        LocalDate effectiveTo = to != null ? to : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(30);

        AdminReportResponse report = generatePayoutsReport(effectiveFrom, effectiveTo, 0, Integer.MAX_VALUE);
        requireAvailable(report);

        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Date,Payouts,Paid,Pending,Failed,Total Amount,Paid Amount\r\n");

        for (Map<String, Object> row : report.rows()) {
            sb.append(cell(str(row.get("date")))).append(',')
              .append(cell(str(row.get("payouts")))).append(',')
              .append(cell(str(row.get("paid")))).append(',')
              .append(cell(str(row.get("pending")))).append(',')
              .append(cell(str(row.get("failed")))).append(',')
              .append(cell(str(row.get("totalAmount")))).append(',')
              .append(cell(str(row.get("paidAmount")))).append("\r\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("payouts-%s-to-%s.csv", effectiveFrom, effectiveTo);
        log.info("event=PAYOUTS_REPORT_EXPORTED actorId={} rows={}", actorId, report.rows().size());
        return new CsvExport(bytes, filename, report.rows().size());
    }

    private static class TransactionDayAggregator {
        final String date;
        long transactions = 0;
        long paid = 0;
        long refunded = 0;
        BigDecimal grossAmount = BigDecimal.ZERO;
        BigDecimal commission = BigDecimal.ZERO;
        BigDecimal refundedAmount = BigDecimal.ZERO;

        TransactionDayAggregator(String date) {
            this.date = date;
        }

        void addRow(AdminTransactionReportRow row) {
            transactions++;
            if (row.status() == PaymentStatus.CAPTURED
                    || row.status() == PaymentStatus.RELEASED
                    || row.status() == PaymentStatus.PARTIALLY_REFUNDED) {
                paid++;
            }
            if (row.status() == PaymentStatus.REFUNDED || row.status() == PaymentStatus.PARTIALLY_REFUNDED) {
                refunded++;
            }
            if (row.grossAmount() != null) {
                grossAmount = grossAmount.add(row.grossAmount());
            }
            if (row.platformCommissionFee() != null) {
                commission = commission.add(row.platformCommissionFee());
            }
            if (row.refundedAmount() != null) {
                refundedAmount = refundedAmount.add(row.refundedAmount());
            }
        }

        void addFallbackTx(AdminTransactionResponse tx) {
            transactions++;
            if (tx.status() == PaymentStatus.CAPTURED
                    || tx.status() == PaymentStatus.RELEASED
                    || tx.status() == PaymentStatus.PARTIALLY_REFUNDED) {
                paid++;
            }
            if (tx.status() == PaymentStatus.REFUNDED || tx.status() == PaymentStatus.PARTIALLY_REFUNDED) {
                refunded++;
            }
            if (tx.amount() != null) {
                grossAmount = grossAmount.add(tx.amount());
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("transactions", transactions);
            map.put("paid", paid);
            map.put("refunded", refunded);
            map.put("grossAmount", grossAmount);
            map.put("commission", commission);
            map.put("refundedAmount", refundedAmount);
            return map;
        }
    }

    private static class PayoutDayAggregator {
        final String date;
        long payouts = 0;
        long paid = 0;
        long pending = 0;
        long failed = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal paidAmount = BigDecimal.ZERO;

        PayoutDayAggregator(String date) {
            this.date = date;
        }

        void addRow(AdminPayoutReportRow row) {
            payouts++;
            BigDecimal amt = row.amount() != null ? row.amount() : BigDecimal.ZERO;
            totalAmount = totalAmount.add(amt);
            if (row.status() == PayoutStatus.PAID) {
                paid++;
                paidAmount = paidAmount.add(amt);
            } else if (row.status() == PayoutStatus.FAILED) {
                failed++;
            } else {
                pending++;
            }
        }

        void addDoc(Document doc) {
            payouts++;
            BigDecimal amt = extractBigDecimal(doc.get("amount"));
            if (amt == null) amt = BigDecimal.ZERO;
            totalAmount = totalAmount.add(amt);
            String status = str(doc.get("status"));
            if ("PAID".equals(status)) {
                paid++;
                paidAmount = paidAmount.add(amt);
            } else if ("FAILED".equals(status) || "REJECTED".equals(status)) {
                failed++;
            } else {
                pending++;
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("payouts", payouts);
            map.put("paid", paid);
            map.put("pending", pending);
            map.put("failed", failed);
            map.put("totalAmount", totalAmount);
            map.put("paidAmount", paidAmount);
            return map;
        }
    }
}
