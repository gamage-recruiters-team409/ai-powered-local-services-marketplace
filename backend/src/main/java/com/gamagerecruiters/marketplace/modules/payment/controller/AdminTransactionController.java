package com.gamagerecruiters.marketplace.modules.payment.controller;

import java.io.IOException;
import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminReconciliationExportService;
import com.gamagerecruiters.marketplace.modules.payment.service.ReconciliationExportBudget;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Provides authorized, read-only access to financial transaction reports.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/transactions")
public class AdminTransactionController {

    private final FinancialReportingFacade reportingFacade;

    public AdminTransactionController(
            FinancialReportingFacade reportingFacade) {
        this.reportingFacade = reportingFacade;
    }

    /**
     * Retrieves transaction records and financial totals for the
     * requested creation-time interval.
     */
    @GetMapping
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'FINANCE_ADMIN')")
    public ResponseEntity<AdminTransactionReportResponse> getTransactions(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        validateRange(from, to);

        if (page < 0 || size < 1 || size > 100 || (long) page * size > 100_000L) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PAGINATION",
                    "Page must be non-negative, size must be between 1 and 100, and offset must not exceed 100000");
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reportingFacade.getTransactionReport(
                        from, to, page, size));
    }

    /**
     * Exports transaction records for the selected interval.
     * This export does not include payout or refund-operation records.
     */
    @GetMapping("/export")
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'FINANCE_ADMIN')")
    public void exportTransactions(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            HttpServletResponse response) throws IOException {

        validateRange(from, to);

        AdminReconciliationExportService.validateExportInterval(from, to);

        java.nio.file.Path temporaryFile =
                java.nio.file.Files.createTempFile("transactions-", ".csv");

        try {
            try (var output = java.nio.file.Files.newOutputStream(temporaryFile);
                 var bounded = ReconciliationExportBudget.limitArchive(output);
                 var writer = new java.io.OutputStreamWriter(
                         bounded, java.nio.charset.StandardCharsets.UTF_8)) {

                reportingFacade.exportTransactionReportCsv(from, to, writer);
            }

            response.setContentType("text/csv");
            response.setCharacterEncoding("UTF-8");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader(
                    "Content-Disposition",
                    "attachment; filename=\"transactions.csv\"");
            response.setContentLengthLong(
                    java.nio.file.Files.size(temporaryFile));

            java.nio.file.Files.copy(
                    temporaryFile, response.getOutputStream());
        } finally {
            java.nio.file.Files.deleteIfExists(temporaryFile);
        }
    }

    private static void validateRange(Instant from, Instant to) {

        if (from == null || to == null || !from.isBefore(to)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REPORTING_INTERVAL",
                    "From timestamp must be before to timestamp");
        }
    }
}