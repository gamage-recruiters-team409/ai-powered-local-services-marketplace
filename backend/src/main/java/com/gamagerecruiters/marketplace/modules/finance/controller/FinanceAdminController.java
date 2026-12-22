package com.gamagerecruiters.marketplace.modules.finance.controller;

import java.time.Instant;
import java.util.Objects;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.http.ContentDispositionHeaders;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.security.FinanceAdminAccess;
import com.gamagerecruiters.marketplace.modules.finance.service.FinanceAdminService;
import com.gamagerecruiters.marketplace.modules.finance.service.FinanceCsvExporter;

/**
 * Controller for Finance Admin console endpoints (FR-ADM-007 + SRS 13.3/13.5).
 * Read-only aggregation over WP07 financial data.
 * Access: FINANCE_ADMIN and SUPER_ADMIN read-only. Others 403, unauthenticated 401.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/finance")
@PreAuthorize(FinanceAdminAccess.FINANCE_AREA_VIEW)
public class FinanceAdminController {

    private static final MediaType CSV = new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8);

    private final FinanceAdminService financeAdminService;
    private final FinanceCsvExporter csvExporter;

    public FinanceAdminController(FinanceAdminService financeAdminService, FinanceCsvExporter csvExporter) {
        this.financeAdminService = Objects.requireNonNull(financeAdminService, "financeAdminService must not be null");
        this.csvExporter = Objects.requireNonNull(csvExporter, "csvExporter must not be null");
    }

    /**
     * Financial Command Center dashboard metrics.
     * GET /api/v1/admin/finance/dashboard?window=14
     */
    @GetMapping("/dashboard")
    public ResponseEntity<FinanceDashboardResponse> getDashboard(
            @RequestParam(name = "window", defaultValue = "14") String window) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(financeAdminService.getDashboard(window));
    }

    /**
     * Reports endpoint for preview and export.
     * GET /api/v1/admin/finance/reports/{type}?from&to&category&format
     */
    @GetMapping("/reports/{type}")
    public ResponseEntity<?> getReport(
            @PathVariable("type") String type,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(name = "category", required = false) String category,
            @RequestParam(name = "format", defaultValue = "json") String format) {

        FinanceReportResponse report = financeAdminService.getReport(type, from, to, category);

        if ("csv".equalsIgnoreCase(format)) {
            FinanceCsvExporter.Export export = csvExporter.exportReport(report);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(CSV);
            headers.set(HttpHeaders.CONTENT_DISPOSITION, ContentDispositionHeaders.attachment(export.filename()));
            headers.add("X-Total-Count", String.valueOf(export.totalMatching()));
            headers.add("X-Export-Truncated", String.valueOf(export.truncated()));
            headers.add("X-Export-Limit", String.valueOf(FinanceCsvExporter.EXPORT_MAX_ROWS));
            return new ResponseEntity<>(export.content(), headers, HttpStatus.OK);
        }

        if ("pdf".equalsIgnoreCase(format)) {
            // Note: Project does not include a server-side PDF generator library (e.g. iText / OpenPDF).
            // Structured data is returned and frontend renders the print/PDF view, as specified in the rules.
            if (!report.available()) {
                throw new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "REPORT_UNAVAILABLE",
                        "The requested report is unavailable for PDF generation: " + report.source()
                );
            }
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(report);
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(report);
    }
}
