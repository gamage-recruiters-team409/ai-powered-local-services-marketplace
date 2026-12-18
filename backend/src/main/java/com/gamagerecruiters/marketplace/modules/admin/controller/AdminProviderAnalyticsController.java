package com.gamagerecruiters.marketplace.modules.admin.controller;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.http.ContentDispositionHeaders;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminProviderAnalyticsService;

/**
 * Controller for Provider Analytics (WP09).
 * Accessible to ADMIN and SUPER_ADMIN (read-only view).
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/provider-analytics")
@PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, T(com.gamagerecruiters.marketplace.modules.auth.domain.Role).ADMIN)")
public class AdminProviderAnalyticsController {

    private static final MediaType CSV_MEDIA_TYPE = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final AdminProviderAnalyticsService providerAnalyticsService;

    public AdminProviderAnalyticsController(AdminProviderAnalyticsService providerAnalyticsService) {
        this.providerAnalyticsService = providerAnalyticsService;
    }

    @GetMapping
    public ResponseEntity<?> getProviderAnalytics(
            @RequestParam(defaultValue = "30d") String range,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String historyPeriod,
            @RequestParam(required = false) String format) {

        if ("csv".equalsIgnoreCase(format)) {
            AdminProviderAnalyticsService.CsvExport export = providerAnalyticsService.exportDirectoryCsv(range, category, search);
            return ResponseEntity.ok()
                    .contentType(CSV_MEDIA_TYPE)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositionHeaders.attachment(export.filename()))
                    .header("X-Export-Rows", String.valueOf(export.rows()))
                    .header("X-Export-Truncated", String.valueOf(export.rows() >= 5000))
                    .body(export.bytes());
        }

        AdminProviderAnalyticsResponse response = providerAnalyticsService.getAnalytics(
                range, category, search, page, size, historyPeriod);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportProviderAnalyticsCsv(
            @RequestParam(defaultValue = "30d") String range,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String search) {

        AdminProviderAnalyticsService.CsvExport export = providerAnalyticsService.exportDirectoryCsv(range, category, search);
        return ResponseEntity.ok()
                .contentType(CSV_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositionHeaders.attachment(export.filename()))
                .header("X-Export-Rows", String.valueOf(export.rows()))
                .header("X-Export-Truncated", String.valueOf(export.rows() >= 5000))
                .body(export.bytes());
    }
}
