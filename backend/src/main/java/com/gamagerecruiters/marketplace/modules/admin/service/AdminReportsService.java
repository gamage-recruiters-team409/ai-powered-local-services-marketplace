package com.gamagerecruiters.marketplace.modules.admin.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminReportResponse;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeDecision;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.ResolutionAction;

/**
 * Super Admin Reports service (SRS 13.3 / 13.5).
 * Generates aggregated report data and safe CSV exports.
 */
@Service
public class AdminReportsService {

    private static final Logger log = LoggerFactory.getLogger(AdminReportsService.class);

    private static final String FORMULA_START = "=+-@\t\r";
    private static final String BOM = "\uFEFF";

    private final MongoTemplate mongoTemplate;
    private final Clock clock;

    @Autowired
    public AdminReportsService(MongoTemplate mongoTemplate) {
        this(mongoTemplate, Clock.systemUTC());
    }

    public AdminReportsService(MongoTemplate mongoTemplate, Clock clock) {
        this.mongoTemplate = mongoTemplate;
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
}
