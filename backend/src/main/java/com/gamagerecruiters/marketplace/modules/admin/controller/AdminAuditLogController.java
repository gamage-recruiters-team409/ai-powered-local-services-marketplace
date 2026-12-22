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
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogSummaryResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminPageResponse;
import com.gamagerecruiters.marketplace.modules.admin.security.SuperAdminAccess;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAuditLogService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;

/**
 * Read-only admin audit log. Accessible to ADMIN (scoped operational view) and SUPER_ADMIN (full view).
 * There is intentionally no update or delete endpoint.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/audit-logs")
@PreAuthorize(AdminAuditLogService.ADMIN_AREA_VIEW)
public class AdminAuditLogController {

    private static final MediaType CSV_MEDIA_TYPE = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final AdminAuditLogService auditLogService;

    public AdminAuditLogController(AdminAuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public ResponseEntity<?> getAuditLogs(
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String targetUserId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + AdminAuditLogService.DEFAULT_PAGE_SIZE) int size,
            @RequestParam(required = false) String format) {

        Role callerRole = CurrentUser.getRole();

        if ("csv".equalsIgnoreCase(format)) {
            AdminAuditLogService.CsvExport export = auditLogService.exportCsv(
                    callerRole, actorId, targetUserId, action, search, from, to);
            return ResponseEntity.ok()
                    .contentType(CSV_MEDIA_TYPE)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositionHeaders.attachment(export.filename()))
                    .header("X-Export-Rows", String.valueOf(export.rows()))
                    .header("X-Export-Truncated", String.valueOf(export.rows() >= 5000))
                    .body(export.bytes());
        }

        AdminPageResponse<AdminAuditLogResponse> response = auditLogService.search(
                callerRole, actorId, targetUserId, action, search, from, to, page, size);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/summary")
    @PreAuthorize(SuperAdminAccess.SUPER_ADMIN_AREA_EDIT)
    public ResponseEntity<AdminAuditLogSummaryResponse> getAuditLogSummary(
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String targetUserId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {

        return ResponseEntity.ok(auditLogService.getSummary(actorId, targetUserId, action, search, from, to));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportAuditLogsCsv(
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String targetUserId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {

        Role callerRole = CurrentUser.getRole();
        AdminAuditLogService.CsvExport export = auditLogService.exportCsv(
                callerRole, actorId, targetUserId, action, search, from, to);

        return ResponseEntity.ok()
                .contentType(CSV_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositionHeaders.attachment(export.filename()))
                .header("X-Export-Rows", String.valueOf(export.rows()))
                .header("X-Export-Truncated", String.valueOf(export.rows() >= 5000))
                .body(export.bytes());
    }
}
