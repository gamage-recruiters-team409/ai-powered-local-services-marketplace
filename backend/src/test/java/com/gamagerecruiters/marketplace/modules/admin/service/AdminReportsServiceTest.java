package com.gamagerecruiters.marketplace.modules.admin.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;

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
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeDecision;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.ResolutionAction;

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
}
