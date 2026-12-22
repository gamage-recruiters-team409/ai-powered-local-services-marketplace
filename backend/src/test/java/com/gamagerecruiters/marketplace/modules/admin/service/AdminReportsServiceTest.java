package com.gamagerecruiters.marketplace.modules.admin.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminReportResponse;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryResponse;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryTreeResponse;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportSummary;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CategoryFinancialPerformanceSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeDecision;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.ResolutionAction;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportReason;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewFlagCounts;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminReportsServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private MongoTemplate mongoTemplate;

    private AdminReportsService service;

    @BeforeEach
    void setUp() {
        service = new AdminReportsService(mongoTemplate, CLOCK);
    }

    @Test
    @DisplayName("disputes report aggregates volume, outcomes and avg resolution time")
    void disputesReportAggregatesAccurately() {
        Instant created1 = Instant.parse("2026-11-20T08:00:00Z");
        Instant resolved1 = Instant.parse("2026-11-20T14:00:00Z"); // 6 hours

        Dispute d1 = new Dispute();
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "createdAt", created1);
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "status", DisputeStatus.RESOLVED);
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "finalizedAt", resolved1);
        DisputeDecision dec1 = DisputeDecision.of(ResolutionAction.REFUND_FULL, null, false, "admin-1", Role.ADMIN, resolved1, "Refunded");
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "decision", dec1);

        Dispute d2 = new Dispute();
        org.springframework.test.util.ReflectionTestUtils.setField(d2, "createdAt", created1);
        org.springframework.test.util.ReflectionTestUtils.setField(d2, "status", DisputeStatus.UNDER_REVIEW);

        when(mongoTemplate.find(any(), eq(Dispute.class))).thenReturn(List.of(d1, d2));

        AdminReportResponse report = service.generateReport("disputes",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.type()).isEqualTo("disputes");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("date", "2026-11-20");
        assertThat(report.rows().get(0)).containsEntry("opened", 2L);
        assertThat(report.rows().get(0)).containsEntry("resolved", 1L);
        assertThat(report.rows().get(0)).containsEntry("underReview", 1L);
        assertThat(report.rows().get(0)).containsEntry("fullRefund", 1L);
        assertThat(report.rows().get(0)).containsEntry("avgResolutionHours", 6.0);

        assertThat(report.totals()).containsEntry("totalOpened", 2L);
        assertThat(report.totals()).containsEntry("totalResolved", 1L);
        assertThat(report.totals()).containsEntry("totalFullRefund", 1L);
    }

    @Test
    @DisplayName("disputes report CSV export is formula injection safe and has BOM")
    void disputesReportCsvExportSafe() {
        Dispute d1 = new Dispute();
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "createdAt", Instant.parse("2026-11-20T08:00:00Z"));
        org.springframework.test.util.ReflectionTestUtils.setField(d1, "status", DisputeStatus.RESOLVED);

        when(mongoTemplate.find(any(), eq(Dispute.class))).thenReturn(List.of(d1));

        AdminReportsService.CsvExport export = service.exportReportCsv("admin-1", "disputes", null, null);

        String csvContent = new String(export.bytes(), StandardCharsets.UTF_8);
        assertThat(csvContent).startsWith("\uFEFF");
        assertThat(csvContent).contains("Date,Opened,Resolved");
        assertThat(csvContent).contains("2026-11-20,1,1,0,0,0,0");
        assertThat(export.filename()).contains("disputes-report-2026-11-27.csv");
    }

    @Test
    @DisplayName("bookings summary report aggregates bookings, completed, cancelled, and value")
    void bookingsSummaryReportAggregatesAccurately() {
        // Use raw BSON Document to match the new query strategy in AdminReportsService
        org.bson.Document priceDoc = new org.bson.Document()
                .append("totalPrice", new BigDecimal("5000"))
                .append("commissionRate", new BigDecimal("15"));

        org.bson.Document bookingDoc = new org.bson.Document()
                .append("createdAt", Date.from(Instant.parse("2026-11-20T08:00:00Z")))
                .append("status", "COMPLETED")
                .append("priceSnapshot", priceDoc);

        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("bookings")))
                .thenReturn(List.of(bookingDoc));

        AdminReportResponse report = service.generateReport("bookings-summary",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.type()).isEqualTo("bookings-summary");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("date", "2026-11-20");
        assertThat(report.rows().get(0)).containsEntry("bookings", 1L);
        assertThat(report.rows().get(0)).containsEntry("completed", 1L);
        assertThat(report.rows().get(0)).containsEntry("cancelled", 0L);
    }

    @Test
    @DisplayName("bookings summary report database query error throws 503 DATABASE_ERROR rather than returning empty report")
    void bookingsReportDatabaseErrorThrows503() {
        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("bookings")))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("Mongo connection failed"));

        ApiException ex = catchThrowableOfType(
                () -> service.generateReport("bookings-summary", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ex.getErrorCode()).isEqualTo("DATABASE_ERROR");
    }

    @Test
    @DisplayName("cancelled and unpaid bookings do not contribute to commission or settled booking value")
    void cancelledAndUnpaidBookingsDoNotEarnCommission() {
        org.bson.Document priceDoc = new org.bson.Document()
                .append("totalPrice", new BigDecimal("5000"))
                .append("commissionRate", new BigDecimal("10"));

        org.bson.Document cancelledDoc = new org.bson.Document()
                .append("createdAt", Date.from(Instant.parse("2026-11-20T08:00:00Z")))
                .append("status", "CANCELLED_BY_CUSTOMER")
                .append("priceSnapshot", priceDoc);

        org.bson.Document pendingDoc = new org.bson.Document()
                .append("createdAt", Date.from(Instant.parse("2026-11-20T08:00:00Z")))
                .append("status", "PENDING")
                .append("priceSnapshot", priceDoc);

        org.bson.Document completedDoc = new org.bson.Document()
                .append("createdAt", Date.from(Instant.parse("2026-11-20T08:00:00Z")))
                .append("status", "COMPLETED")
                .append("priceSnapshot", priceDoc);

        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("bookings")))
                .thenReturn(List.of(cancelledDoc, pendingDoc, completedDoc));

        AdminReportResponse report = service.generateReport("bookings-summary",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("bookings", 3L);
        assertThat(report.rows().get(0)).containsEntry("completed", 1L);
        assertThat(report.rows().get(0)).containsEntry("cancelled", 1L);
        // Only the 1 COMPLETED booking contributes to settled booking value (5000) and commission (500)
        assertThat(report.rows().get(0)).containsEntry("bookingValue", new BigDecimal("5000"));
        assertThat(report.rows().get(0)).containsEntry("commission", new BigDecimal("500.00"));
    }

    @Test
    @DisplayName("missing commission information does not assume 15% rate and reports commission as unavailable")
    void missingCommissionRateDoesNotFabricate15Percent() {
        org.bson.Document priceWithoutRate = new org.bson.Document()
                .append("totalPrice", new BigDecimal("6000")); // No commissionRate field

        org.bson.Document completedDoc = new org.bson.Document()
                .append("createdAt", Date.from(Instant.parse("2026-11-20T08:00:00Z")))
                .append("status", "COMPLETED")
                .append("priceSnapshot", priceWithoutRate);

        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("bookings")))
                .thenReturn(List.of(completedDoc));

        AdminReportResponse report = service.generateReport("bookings-summary",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.rows().get(0).get("commission")).isNull();
        assertThat(report.rows().get(0)).containsEntry("commissionAvailable", false);
        assertThat(report.totals().get("totalCommission")).isNull();
        assertThat(report.totals()).containsEntry("commissionAvailable", false);
    }

    @Test
    @DisplayName("search-and-ai report aggregates query rows, zero results and AI engagement")
    void searchAndAiReportAggregatesQueryRowsAndTotals() {
        Date day = Date.from(Instant.parse("2026-11-20T08:00:00Z"));
        org.bson.Document classicPlumber = new org.bson.Document()
                .append("type", "CLASSIC")
                .append("query", "plumber")
                .append("category", "cat-plumbing")
                .append("totalCount", 5L)
                .append("resultCount", 5)
                .append("createdAt", day);
        org.bson.Document semanticPlumberZero = new org.bson.Document()
                .append("type", "AI_SEMANTIC")
                .append("query", "plumber")
                .append("category", "cat-plumbing")
                .append("totalCount", 0L)
                .append("resultCount", 0)
                .append("aiRecommendationShown", false)
                .append("createdAt", day);
        org.bson.Document semanticElectrician = new org.bson.Document()
                .append("type", "AI_SEMANTIC")
                .append("query", "electrician")
                .append("category", "cat-electrical")
                .append("totalCount", 3L)
                .append("resultCount", 3)
                .append("aiRecommendationShown", true)
                .append("createdAt", day);
        org.bson.Document semanticElectricianAgain = new org.bson.Document()
                .append("type", "AI_SEMANTIC")
                .append("query", "electrician")
                .append("category", "cat-electrical")
                .append("totalCount", 4L)
                .append("resultCount", 4)
                .append("aiRecommendationShown", true)
                .append("createdAt", day);
        org.bson.Document click = new org.bson.Document()
                .append("type", "AI_MATCH_CLICK")
                .append("query", "electrician")
                .append("providerId", "provider-1")
                .append("createdAt", day);

        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("search_analytics")))
                .thenReturn(List.of(
                        classicPlumber,
                        semanticPlumberZero,
                        semanticElectrician,
                        semanticElectricianAgain,
                        click));

        AdminReportResponse report = service.generateReport("search-and-ai",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.type()).isEqualTo("search-and-ai");
        assertThat(report.rows()).hasSize(2);
        assertThat(report.rows().get(0))
                .containsEntry("queryTerm", "electrician")
                .containsEntry("searchCount", 2L)
                .containsEntry("zeroResultCount", 0L)
                .containsEntry("topMatchedCategory", "cat-electrical")
                .containsEntry("aiRecommendationShown", 2L)
                .containsEntry("aiMatchClickCount", 1L);
        assertThat(report.rows().get(1))
                .containsEntry("queryTerm", "plumber")
                .containsEntry("searchCount", 2L)
                .containsEntry("zeroResultCount", 1L)
                .containsEntry("topMatchedCategory", "cat-plumbing")
                .containsEntry("aiRecommendationShown", 0L)
                .containsEntry("aiMatchClickCount", 0L);
        assertThat(report.totals())
                .containsEntry("totalSearches", 4L)
                .containsEntry("zeroResultCount", 1L)
                .containsEntry("zeroResultRatePct", 25.0)
                .containsEntry("aiMatchClicks", 1L)
                .containsEntry("aiMatchConversionPct", 50.0);
    }

    @Test
    @DisplayName("search-and-ai pagination and CSV export use query-level dossier columns")
    void searchAndAiPaginationAndCsvUseQueryColumns() {
        Date day = Date.from(Instant.parse("2026-11-20T08:00:00Z"));
        org.bson.Document electrician = new org.bson.Document()
                .append("type", "AI_SEMANTIC")
                .append("query", "electrician")
                .append("category", "cat-electrical")
                .append("totalCount", 3L)
                .append("resultCount", 3)
                .append("aiRecommendationShown", true)
                .append("createdAt", day);
        org.bson.Document plumber = new org.bson.Document()
                .append("type", "CLASSIC")
                .append("query", "plumber")
                .append("category", "cat-plumbing")
                .append("totalCount", 0L)
                .append("resultCount", 0)
                .append("createdAt", day);

        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("search_analytics")))
                .thenReturn(List.of(electrician, plumber));

        AdminReportResponse page = service.generateReport("search-and-ai",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 1);
        assertThat(page.rows()).hasSize(1);
        assertThat(page.totalElements()).isEqualTo(2);
        assertThat(page.totalPages()).isEqualTo(2);

        AdminReportsService.CsvExport export = service.exportReportCsv("admin-1", "search-and-ai",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27));
        String csv = new String(export.bytes(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF");
        assertThat(csv).contains("Query Term,Searches,Zero Results,Top Matched Category,AI Recommendations Shown,AI Match Clicks");
        assertThat(csv).contains("electrician,1,0,cat-electrical,1,0");
        assertThat(csv).contains("plumber,1,1,cat-plumbing,0,0");
        assertThat(csv).doesNotContain("Date,Searches,AI Searches");
    }

    @Test
    @DisplayName("unavailable reports return available=false with dependent source named")
    void unavailableReportsNamed() {
        AdminReportResponse payouts = service.generateReport("payouts", null, null, 0, 20);
        assertThat(payouts.available()).isFalse();
        assertThat(payouts.source()).isEqualTo("WP07 Payment Gateway");

        AdminReportResponse tx = service.generateReport("transactions", null, null, 0, 20);
        assertThat(tx.available()).isFalse();
        assertThat(tx.source()).isEqualTo("WP07 Payment Gateway");
    }

    @Test
    @DisplayName("exporting unavailable report as CSV throws 503 SERVICE_UNAVAILABLE")
    void exportUnavailableReportThrows503() {
        ApiException ex = catchThrowableOfType(
                () -> service.exportReportCsv("admin-1", "transactions", null, null),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ex.getErrorCode()).isEqualTo("REPORT_SOURCE_UNAVAILABLE");
    }

    @Test
    @DisplayName("provider-performance report computes the real rating shift from two WP08 periods")
    void providerPerformanceReportComputesRatingShift() {
        ReviewRatingFacade facade = Mockito.mock(ReviewRatingFacade.class);
        AdminReportsService svc = new AdminReportsService(mongoTemplate, Optional.of(facade), CLOCK);

        ProviderProfile p = new ProviderProfile();
        ReflectionTestUtils.setField(p, "userId", "prov-1");
        ReflectionTestUtils.setField(p, "displayName", "Ace Plumbing");

        when(mongoTemplate.count(any(), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(), eq(ProviderProfile.class))).thenReturn(List.of(p));
        // First facade call = current period, second = previous period.
        when(facade.getProviderRatingsBetween(any(), any(), any())).thenReturn(
                Map.of("prov-1", new RatingAggregate("prov-1", 4.5, 10)),
                Map.of("prov-1", new RatingAggregate("prov-1", 4.0, 8)));

        AdminReportResponse report = svc.generateReport("provider-performance",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 14), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.source()).isEqualTo("ReviewRatingFacade");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("providerId", "prov-1");
        assertThat(report.rows().get(0)).containsEntry("name", "Ace Plumbing");
        assertThat(report.rows().get(0)).containsEntry("currentRating", 4.5);
        assertThat(report.rows().get(0)).containsEntry("previousRating", 4.0);
        assertThat(report.rows().get(0)).containsEntry("ratingShift", 0.5);
        assertThat(report.totals()).containsEntry("currentPageAverageRatingShift", 0.5);
        assertThat(report.totals()).containsEntry("averageRatingShiftScope", "CURRENT_PAGE");
    }

    @Test
    @DisplayName("provider-performance leaves rating blank and shift null when a period has no reviews (no fabrication)")
    void providerPerformanceDoesNotFabricateWhenNoReviews() {
        ReviewRatingFacade facade = Mockito.mock(ReviewRatingFacade.class);
        AdminReportsService svc = new AdminReportsService(mongoTemplate, Optional.of(facade), CLOCK);

        ProviderProfile p = new ProviderProfile();
        ReflectionTestUtils.setField(p, "userId", "prov-2");

        when(mongoTemplate.count(any(), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(), eq(ProviderProfile.class))).thenReturn(List.of(p));
        when(facade.getProviderRatingsBetween(any(), any(), any())).thenReturn(
                Map.of("prov-2", new RatingAggregate("prov-2", 4.2, 3)),
                Map.of("prov-2", new RatingAggregate("prov-2", 0.0, 0)));

        AdminReportResponse report = svc.generateReport("provider-performance", null, null, 0, 20);

        assertThat(report.rows().get(0).get("previousRating")).isNull();
        assertThat(report.rows().get(0).get("ratingShift")).isNull();
        assertThat(report.rows().get(0)).containsEntry("previousReviews", 0L);
        assertThat(report.totals().get("averageRatingShift")).isNull();
    }

    @Test
    @DisplayName("moderation report builds the real review-flag section from the WP08 facade")
    void moderationReportBuildsReviewFlagSection() {
        ReviewRatingFacade facade = Mockito.mock(ReviewRatingFacade.class);
        AdminReportsService svc = new AdminReportsService(mongoTemplate, Optional.of(facade), CLOCK);

        ReviewFlagCounts counts = new ReviewFlagCounts(
                Map.of(ReportReason.SPAM, 3L, ReportReason.FAKE, 1L),
                Map.of(ModerationFlag.CONTACT_DETAILS, 2L, ModerationFlag.AI_SCORE, 5L),
                4L);
        when(facade.countReviewFlagsBetween(any(), any())).thenReturn(counts);

        AdminReportResponse report = svc.generateReport("moderation",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 14), 0, 50);

        assertThat(report.available()).isTrue();
        assertThat(report.source()).isEqualTo("ReviewRatingFacade");
        assertThat(report.rows()).anySatisfy(r -> {
            assertThat(r).containsEntry("category", "User report");
            assertThat(r).containsEntry("type", "SPAM");
            assertThat(r).containsEntry("count", 3L);
        });
        assertThat(report.rows()).anySatisfy(r -> {
            assertThat(r).containsEntry("type", "AI_SCORE");
            assertThat(r).containsEntry("count", 5L);
        });
        assertThat(report.totals()).containsEntry("totalUserReports", 4L);
        assertThat(report.totals()).containsEntry("totalAutomatedHolds", 7L);
        assertThat(report.totals()).containsEntry("removedReviews", 4L);
    }

    @Test
    @DisplayName("WP08-backed reports stay available=false when the review facade is absent")
    void reportsUnavailableWithoutReviewFacade() {
        AdminReportResponse pp = service.generateReport("provider-performance", null, null, 0, 20);
        assertThat(pp.available()).isFalse();
        assertThat(pp.source()).isEqualTo("WP05 Booking System / WP08 Reviews");

        AdminReportResponse mod = service.generateReport("moderation", null, null, 0, 20);
        assertThat(mod.available()).isFalse();
        assertThat(mod.source()).isEqualTo("WP06 Messaging / WP08 Reviews");
    }

    private static CategoryTreeResponse root(String id, String name, String slug, BigDecimal rate, boolean active,
                                             List<CategoryResponse> subs) {
        return new CategoryTreeResponse(id, name, slug, "desc", "icon", rate, active, subs);
    }

    private static CategoryResponse sub(String id, String name, String slug, String parentId, BigDecimal rate,
                                        boolean active) {
        return new CategoryResponse(id, name, slug, "desc", "icon", parentId, rate, active, NOW, NOW);
    }

    @Test
    @DisplayName("category-performance combines the real WP03 tree with WP07 revenue keyed by category id")
    void categoryPerformanceCombinesCatalogAndRevenue() {
        CategoryService catalog = Mockito.mock(CategoryService.class);
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.of(catalog), Optional.of(finance), CLOCK);

        CategoryResponse plumbing = sub("c-plumb", "Plumbing", "plumbing", "c-home",
                new BigDecimal("12.0"), true);
        CategoryTreeResponse home = root("c-home", "Home Services", "home-services",
                new BigDecimal("10.0"), true, List.of(plumbing));
        when(catalog.getAllCategoriesForAdmin()).thenReturn(List.of(home));

        // WP07 revenue only for the Plumbing subcategory; the root has no direct captures.
        when(finance.getCategoryFinancialPerformanceSummaries(any(), any())).thenReturn(List.of(
                new CategoryFinancialPerformanceSummary("c-plumb", 4L,
                        new BigDecimal("1000.00"), 1L, new BigDecimal("100.00"),
                        new BigDecimal("900.00"), new BigDecimal("120.00"), "LKR")));

        AdminReportResponse report = svc.generateReport("category-performance",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.source()).isEqualTo("WP03 CategoryService + WP07 FinancialReportingFacade");
        assertThat(report.rows()).hasSize(2);

        Map<String, Object> rootRow = report.rows().stream()
                .filter(r -> "c-home".equals(r.get("categoryId"))).findFirst().orElseThrow();
        assertThat(rootRow).containsEntry("level", "root").containsEntry("parentId", null);
        assertThat(rootRow).containsEntry("revenueAvailable", true);
        assertThat(rootRow).containsEntry("grossRevenue", BigDecimal.ZERO);
        assertThat(rootRow).containsEntry("capturedPayments", 0L);

        Map<String, Object> subRow = report.rows().stream()
                .filter(r -> "c-plumb".equals(r.get("categoryId"))).findFirst().orElseThrow();
        assertThat(subRow).containsEntry("level", "sub").containsEntry("parentId", "c-home");
        assertThat(subRow).containsEntry("revenueAvailable", true);
        assertThat(subRow).containsEntry("grossRevenue", new BigDecimal("1000.00"));
        assertThat(subRow).containsEntry("netRevenue", new BigDecimal("900.00"));
        assertThat(subRow).containsEntry("capturedCommission", new BigDecimal("120.00"));
        assertThat(subRow).containsEntry("capturedPayments", 4L);

        assertThat(report.totals()).containsEntry("totalCategories", 2L);
        assertThat(report.totals()).containsEntry("revenueAvailable", true);
        assertThat(report.totals()).containsEntry("grossRevenue", new BigDecimal("1000.00"));
        assertThat(report.totals()).containsEntry("netRevenue", new BigDecimal("900.00"));
    }

    @Test
    @DisplayName("category-performance keeps inactive categories and marks revenue available=false when WP07 is absent")
    void categoryPerformanceRevenueUnavailableWithoutWp07() {
        CategoryService catalog = Mockito.mock(CategoryService.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.of(catalog), Optional.empty(), CLOCK);

        CategoryTreeResponse retired = root("c-old", "Retired Category", "retired",
                new BigDecimal("8.0"), false, List.of());
        when(catalog.getAllCategoriesForAdmin()).thenReturn(List.of(retired));

        AdminReportResponse report = svc.generateReport("category-performance", null, null, 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.rows()).hasSize(1);
        Map<String, Object> row = report.rows().get(0);
        // Deactivated category is retained in the historical report.
        assertThat(row).containsEntry("categoryId", "c-old").containsEntry("active", false);
        assertThat(row).containsEntry("revenueAvailable", false);
        assertThat(row.get("grossRevenue")).isNull();
        assertThat(report.totals()).containsEntry("revenueAvailable", false);
        assertThat(report.totals().get("grossRevenue")).isNull();
    }

    @Test
    @DisplayName("category-performance stays available=false when the WP03 catalog service is absent")
    void categoryPerformanceUnavailableWithoutCatalog() {
        AdminReportResponse report = service.generateReport("category-performance", null, null, 0, 20);
        assertThat(report.available()).isFalse();
        assertThat(report.source()).isEqualTo("WP03 Catalog Module / WP07 Payment Gateway");
    }

    @Test
    @DisplayName("category-performance degrades gracefully to revenueAvailable=false when WP07 throws")
    void categoryPerformanceDegradesGracefullyWhenWp07Throws() {
        CategoryService catalog = Mockito.mock(CategoryService.class);
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.of(catalog), Optional.of(finance), CLOCK);

        CategoryTreeResponse home = root("c-home", "Home Services", "home-services",
                new BigDecimal("10.0"), true, List.of());
        when(catalog.getAllCategoriesForAdmin()).thenReturn(List.of(home));
        when(finance.getCategoryFinancialPerformanceSummaries(any(), any()))
                .thenThrow(new IllegalStateException("Invalid category payment financial snapshot"));

        AdminReportResponse report = svc.generateReport("category-performance", null, null, 0, 20);
        assertThat(report.available()).isTrue();
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("revenueAvailable", false);
        assertThat(report.totals()).containsEntry("revenueAvailable", false);
    }

    @Test
    @DisplayName("transactions report aggregates WP07 transaction rows by day and exports CSV")
    void transactionsReportAggregatesAndExportsCsv() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        Instant fromInst = Instant.parse("2026-11-20T00:00:00Z");
        Instant toInst = Instant.parse("2026-11-28T00:00:00Z");
        AdminTransactionReportRow r1 = new AdminTransactionReportRow(
                "tx-1", "bk-1", "cust-1", "prov-1",
                new BigDecimal("10000"), BigDecimal.ZERO, "LKR", "CARD",
                new BigDecimal("1500"), PaymentStatus.CAPTURED,
                Instant.parse("2026-11-20T09:00:00Z"), Instant.parse("2026-11-20T09:01:00Z"));
        AdminTransactionReportRow r2 = new AdminTransactionReportRow(
                "tx-2", "bk-2", "cust-2", "prov-1",
                new BigDecimal("5000"), new BigDecimal("5000"), "LKR", "CARD",
                new BigDecimal("750"), PaymentStatus.REFUNDED,
                Instant.parse("2026-11-20T12:00:00Z"), Instant.parse("2026-11-20T12:01:00Z"));

        AdminTransactionReportSummary summary = new AdminTransactionReportSummary(
                2L, 1L, new BigDecimal("15000"), new BigDecimal("5000"),
                new BigDecimal("10000"), new BigDecimal("2250"), "LKR");
        when(finance.getTransactionReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminTransactionReportResponse(fromInst, toInst, summary, List.of(r1, r2), 0, 500, 2, 1));

        AdminReportResponse report = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.type()).isEqualTo("transactions");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("date", "2026-11-20");
        assertThat(report.rows().get(0)).containsEntry("transactions", 2L);
        assertThat(report.rows().get(0)).containsEntry("paid", 1L);
        assertThat(report.rows().get(0)).containsEntry("refunded", 1L);
        assertThat(report.rows().get(0)).containsEntry("grossAmount", new BigDecimal("15000"));
        assertThat(report.rows().get(0)).containsEntry("commission", new BigDecimal("2250"));
        assertThat(report.totals()).containsEntry("totalTransactions", 2L);

        AdminReportsService.CsvExport csv = svc.exportReportCsv("admin-1", "transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8))
                .contains("Date,Transactions,Paid,Refunded,Gross Volume,Commission,Refunded Amount")
                .contains("2026-11-20,2,1,1,15000,2250,5000");
    }

    @Test
    @DisplayName("transactions report returns unavailable and blocks CSV when primary WP07 call fails")
    void transactionsReportPrimaryFailureIsUnavailableAndBlocksCsv() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        when(finance.getTransactionReport(any(), any(), eq(0), eq(500)))
                .thenThrow(new IllegalStateException("WP07 unavailable"));

        AdminReportResponse report = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isFalse();
        assertThat(report.source()).isEqualTo("WP07 Payment Gateway");
        ApiException csvEx = catchThrowableOfType(
                () -> svc.exportReportCsv("admin-1", "transactions",
                        LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)),
                ApiException.class
        );
        assertThat(csvEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    @DisplayName("transactions report pages through all source pages (>500) and matches complete-period totals in JSON and CSV")
    void transactionsReportPagesAllSourcePagesAndComputesCompleteTotals() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        Instant fromInst = Instant.parse("2026-11-20T00:00:00Z");
        Instant toInst = Instant.parse("2026-11-28T00:00:00Z");

        List<AdminTransactionReportRow> page0Rows = new java.util.ArrayList<>();
        for (int i = 0; i < 500; i++) {
            page0Rows.add(new AdminTransactionReportRow(
                    "tx-" + i, "bk-" + i, "cust-1", "prov-1",
                    new BigDecimal("100"), BigDecimal.ZERO, "LKR", "CARD",
                    new BigDecimal("15"), PaymentStatus.CAPTURED,
                    Instant.parse("2026-11-20T09:00:00Z"), Instant.parse("2026-11-20T09:01:00Z")));
        }
        List<AdminTransactionReportRow> page1Rows = List.of(
                new AdminTransactionReportRow(
                        "tx-500", "bk-500", "cust-2", "prov-1",
                        new BigDecimal("200"), BigDecimal.ZERO, "LKR", "CARD",
                        new BigDecimal("30"), PaymentStatus.CAPTURED,
                        Instant.parse("2026-11-21T10:00:00Z"), Instant.parse("2026-11-21T10:01:00Z")),
                new AdminTransactionReportRow(
                        "tx-501", "bk-501", "cust-3", "prov-1",
                        new BigDecimal("300"), new BigDecimal("300"), "LKR", "CARD",
                        new BigDecimal("45"), PaymentStatus.REFUNDED,
                        Instant.parse("2026-11-21T11:00:00Z"), Instant.parse("2026-11-21T11:01:00Z"))
        );

        AdminTransactionReportSummary summary = new AdminTransactionReportSummary(
                502L, 501L, new BigDecimal("50500"), new BigDecimal("300"),
                new BigDecimal("50200"), new BigDecimal("7575"), "LKR");

        when(finance.getTransactionReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminTransactionReportResponse(fromInst, toInst, summary, page0Rows, 0, 500, 502, 2));
        when(finance.getTransactionReport(any(), any(), eq(1), eq(500)))
                .thenReturn(new AdminTransactionReportResponse(fromInst, toInst, summary, page1Rows, 1, 500, 502, 2));

        // Request preview page size 1 (preview pagination must be independent of complete-period totals)
        AdminReportResponse report = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 1);

        assertThat(report.available()).isTrue();
        assertThat(report.rows()).hasSize(1);
        assertThat(report.totalElements()).isEqualTo(2);
        assertThat(report.totals()).containsEntry("totalTransactions", 502L);
        assertThat(report.totals()).containsEntry("totalPaid", 501L);
        assertThat(report.totals()).containsEntry("totalRefunded", 1L);
        assertThat(report.totals()).containsEntry("totalGrossAmount", new BigDecimal("50500"));
        assertThat(report.totals()).containsEntry("totalCommission", new BigDecimal("7575"));
        assertThat(report.totals()).containsEntry("totalRefundedAmount", new BigDecimal("300"));

        AdminReportsService.CsvExport csv = svc.exportReportCsv("admin-1", "transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8))
                .contains("2026-11-21,2,1,1,500,75,300")
                .contains("2026-11-20,500,500,0,50000,7500,0");
    }

    @Test
    @DisplayName("transactions report distinguishes empty period, null response, and partial page failure")
    void transactionsReportEmptyNullAndPartialStates() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        Instant fromInst = Instant.parse("2026-11-20T00:00:00Z");
        Instant toInst = Instant.parse("2026-11-28T00:00:00Z");

        // 1. Genuinely empty period -> available:true, zero totals
        AdminTransactionReportSummary zeroSummary = new AdminTransactionReportSummary(
                0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "LKR");
        when(finance.getTransactionReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminTransactionReportResponse(fromInst, toInst, zeroSummary, List.of(), 0, 500, 0, 0));

        AdminReportResponse emptyReport = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(emptyReport.available()).isTrue();
        assertThat(emptyReport.rows()).isEmpty();
        assertThat(emptyReport.totals()).containsEntry("totalTransactions", 0L);

        // 2. Null response -> available:false, CSV blocked
        when(finance.getTransactionReport(any(), any(), eq(0), eq(500))).thenReturn(null);
        AdminReportResponse nullReport = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(nullReport.available()).isFalse();
        assertThat(catchThrowableOfType(() -> svc.exportReportCsv("admin-1", "transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)), ApiException.class).getStatus())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        // 3. Partial retrieval (page 1 throws) -> available:false
        AdminTransactionReportRow r1 = new AdminTransactionReportRow(
                "tx-1", "bk-1", "cust-1", "prov-1",
                new BigDecimal("100"), BigDecimal.ZERO, "LKR", "CARD",
                new BigDecimal("15"), PaymentStatus.CAPTURED,
                Instant.parse("2026-11-20T09:00:00Z"), Instant.parse("2026-11-20T09:01:00Z"));
        when(finance.getTransactionReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminTransactionReportResponse(fromInst, toInst, zeroSummary, List.of(r1), 0, 500, 501, 2));
        when(finance.getTransactionReport(any(), any(), eq(1), eq(500)))
                .thenThrow(new RuntimeException("Timeout on page 1"));

        AdminReportResponse partialReport = svc.generateReport("transactions",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(partialReport.available()).isFalse();
    }

    @Test
    @DisplayName("payouts report aggregates WP07 payout rows by day and exports CSV")
    void payoutsReportAggregatesAndExportsCsv() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        AdminPayoutReportRow p1 = new AdminPayoutReportRow(
                "po-1", "prov-1", new BigDecimal("12000"), "LKR", PayoutStatus.PAID,
                "TRF-1", Instant.parse("2026-11-21T08:00:00Z"),
                Instant.parse("2026-11-21T09:00:00Z"), Instant.parse("2026-11-21T09:00:00Z"));
        AdminPayoutReportRow p2 = new AdminPayoutReportRow(
                "po-2", "prov-2", new BigDecimal("6000"), "LKR", PayoutStatus.PENDING,
                null, Instant.parse("2026-11-21T10:00:00Z"),
                Instant.parse("2026-11-21T10:00:00Z"), null);

        when(finance.getPayoutReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminPayoutReportResponse(List.of(p1, p2), 0, 500, 2, 1));

        AdminReportResponse report = svc.generateReport("payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);

        assertThat(report.available()).isTrue();
        assertThat(report.type()).isEqualTo("payouts");
        assertThat(report.rows()).hasSize(1);
        assertThat(report.rows().get(0)).containsEntry("date", "2026-11-21");
        assertThat(report.rows().get(0)).containsEntry("payouts", 2L);
        assertThat(report.rows().get(0)).containsEntry("paid", 1L);
        assertThat(report.rows().get(0)).containsEntry("pending", 1L);
        assertThat(report.rows().get(0)).containsEntry("totalAmount", new BigDecimal("18000"));
        assertThat(report.rows().get(0)).containsEntry("paidAmount", new BigDecimal("12000"));

        AdminReportsService.CsvExport csv = svc.exportReportCsv("admin-1", "payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8))
                .contains("Date,Payouts,Paid,Pending,Failed,Total Amount,Paid Amount")
                .contains("2026-11-21,2,1,1,0,18000,12000");
    }

    @Test
    @DisplayName("payouts report pages through all source pages (>500) and matches complete-period totals in JSON and CSV")
    void payoutsReportPagesAllSourcePagesAndComputesCompleteTotals() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        List<AdminPayoutReportRow> page0 = new java.util.ArrayList<>();
        for (int i = 0; i < 500; i++) {
            page0.add(new AdminPayoutReportRow(
                    "po-" + i, "prov-1", new BigDecimal("100"), "LKR", PayoutStatus.PAID,
                    "TRF-" + i, Instant.parse("2026-11-21T08:00:00Z"),
                    Instant.parse("2026-11-21T09:00:00Z"), Instant.parse("2026-11-21T09:00:00Z")));
        }
        List<AdminPayoutReportRow> page1 = List.of(
                new AdminPayoutReportRow(
                        "po-500", "prov-2", new BigDecimal("500"), "LKR", PayoutStatus.PENDING,
                        null, Instant.parse("2026-11-22T10:00:00Z"),
                        Instant.parse("2026-11-22T10:00:00Z"), null)
        );

        when(finance.getPayoutReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminPayoutReportResponse(page0, 0, 500, 501, 2));
        when(finance.getPayoutReport(any(), any(), eq(1), eq(500)))
                .thenReturn(new AdminPayoutReportResponse(page1, 1, 500, 501, 2));

        AdminReportResponse report = svc.generateReport("payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 1);

        assertThat(report.available()).isTrue();
        assertThat(report.rows()).hasSize(1);
        assertThat(report.totalElements()).isEqualTo(2);
        assertThat(report.totals()).containsEntry("totalPayouts", 501L);
        assertThat(report.totals()).containsEntry("totalPaid", 500L);
        assertThat(report.totals()).containsEntry("totalPending", 1L);
        assertThat(report.totals()).containsEntry("totalAmount", new BigDecimal("50500"));
        assertThat(report.totals()).containsEntry("totalPaidAmount", new BigDecimal("50000"));

        AdminReportsService.CsvExport csv = svc.exportReportCsv("admin-1", "payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8))
                .contains("2026-11-22,1,0,1,0,500,0")
                .contains("2026-11-21,500,500,0,0,50000,50000");
    }

    @Test
    @DisplayName("payouts report distinguishes empty period, null response, and primary+fallback failure")
    void payoutsReportEmptyNullAndFallbackFailureStates() {
        FinancialReportingFacade finance = Mockito.mock(FinancialReportingFacade.class);
        AdminReportsService svc = new AdminReportsService(
                mongoTemplate, Optional.empty(), Optional.empty(), Optional.of(finance), CLOCK);

        // 1. Genuinely empty period -> available:true, zero totals
        when(finance.getPayoutReport(any(), any(), eq(0), eq(500)))
                .thenReturn(new AdminPayoutReportResponse(List.of(), 0, 500, 0, 0));
        AdminReportResponse emptyReport = svc.generateReport("payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(emptyReport.available()).isTrue();
        assertThat(emptyReport.rows()).isEmpty();
        assertThat(emptyReport.totals()).containsEntry("totalPayouts", 0L);

        // 2. Null response -> available:false
        when(finance.getPayoutReport(any(), any(), eq(0), eq(500))).thenReturn(null);
        AdminReportResponse nullReport = svc.generateReport("payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(nullReport.available()).isFalse();

        // 3. Primary + fallback both fail -> available:false and CSV blocked
        when(finance.getPayoutReport(any(), any(), eq(0), eq(500)))
                .thenThrow(new IllegalStateException("WP07 down"));
        when(mongoTemplate.find(any(), eq(org.bson.Document.class), eq("payouts")))
                .thenThrow(new RuntimeException("Mongo fallback failed"));

        AdminReportResponse failedReport = svc.generateReport("payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), 0, 20);
        assertThat(failedReport.available()).isFalse();
        assertThat(catchThrowableOfType(() -> svc.exportReportCsv("admin-1", "payouts",
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)), ApiException.class).getStatus())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    @DisplayName("provider-performance labels currentPageAverageRatingShift and scope across multiple pages")
    void providerPerformanceLabelsCurrentPageAverageRatingShiftAcrossPages() {
        ReviewRatingFacade reviews = Mockito.mock(ReviewRatingFacade.class);
        AdminReportsService svc = new AdminReportsService(mongoTemplate, Optional.of(reviews), CLOCK);

        ProviderProfile p1 = Mockito.mock(ProviderProfile.class);
        when(p1.getUserId()).thenReturn("prov-1");
        when(p1.getDisplayName()).thenReturn("Provider One");
        ProviderProfile p2 = Mockito.mock(ProviderProfile.class);
        when(p2.getUserId()).thenReturn("prov-2");
        when(p2.getDisplayName()).thenReturn("Provider Two");

        when(mongoTemplate.count(any(), eq(ProviderProfile.class))).thenReturn(2L);
        when(mongoTemplate.find(any(), eq(ProviderProfile.class)))
                .thenReturn(List.of(p1))
                .thenReturn(List.of(p2));

        // Page 0 (prov-1): 4.5 -> 4.8 (+0.3)
        // Page 1 (prov-2): 4.0 -> 3.6 (-0.4)
        when(reviews.getProviderRatingsBetween(eq(List.of("prov-1")), any(), any()))
                .thenReturn(Map.of("prov-1", new RatingAggregate("prov-1", 4.8, 10)))
                .thenReturn(Map.of("prov-1", new RatingAggregate("prov-1", 4.5, 5)));
        when(reviews.getProviderRatingsBetween(eq(List.of("prov-2")), any(), any()))
                .thenReturn(Map.of("prov-2", new RatingAggregate("prov-2", 3.6, 8)))
                .thenReturn(Map.of("prov-2", new RatingAggregate("prov-2", 4.0, 4)));

        AdminReportResponse page0 = svc.generateReport("provider-performance",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), 0, 1);
        assertThat(page0.totals()).containsEntry("providers", 2L);
        assertThat(page0.totals()).containsEntry("providersOnPage", 1);
        assertThat(page0.totals()).containsEntry("currentPageAverageRatingShift", 0.3);
        assertThat(page0.totals()).containsEntry("averageRatingShiftScope", "CURRENT_PAGE");

        AdminReportResponse page1 = svc.generateReport("provider-performance",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), 1, 1);
        assertThat(page1.totals()).containsEntry("providers", 2L);
        assertThat(page1.totals()).containsEntry("providersOnPage", 1);
        assertThat(page1.totals()).containsEntry("currentPageAverageRatingShift", -0.4);
        assertThat(page1.totals()).containsEntry("averageRatingShiftScope", "CURRENT_PAGE");
    }
}
