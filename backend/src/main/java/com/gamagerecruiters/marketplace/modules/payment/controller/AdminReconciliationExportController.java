package com.gamagerecruiters.marketplace.modules.payment.controller;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminReconciliationExportService;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Provides authorized, read-only financial reconciliation exports.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/reconciliation")
public class AdminReconciliationExportController {

    private final AdminReconciliationExportService exportService;

    public AdminReconciliationExportController(
            AdminReconciliationExportService exportService) {

        this.exportService = exportService;
    }

    /**
     * Exports transaction, refund and payout records created within
     * the requested inclusive-start, exclusive-end interval.
     */
    @GetMapping("/export")
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'FINANCE_ADMIN')")
    public void exportReconciliation(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,

            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,

            HttpServletResponse response) throws IOException {

        if (from == null || to == null || !from.isBefore(to)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REPORTING_INTERVAL",
                    "From timestamp must be before to timestamp");
        }

        AdminReconciliationExportService.validateExportInterval(from, to);

        Path archive = Files.createTempFile(
                "wp07-reconciliation-", ".zip");

        try {
            // Complete the archive before committing the HTTP response.
            try (OutputStream output = Files.newOutputStream(archive)) {
                exportService.export(from, to, output);
            }

            response.setContentType("application/zip");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader(
                    "Content-Disposition",
                    "attachment; filename=\"reconciliation.zip\"");
            response.setContentLengthLong(Files.size(archive));

            Files.copy(archive, response.getOutputStream());
        } finally {
            Files.deleteIfExists(archive);
        }
    }
}