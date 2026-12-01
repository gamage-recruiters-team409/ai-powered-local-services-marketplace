package com.gamagerecruiters.marketplace.modules.moderation.controller;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.moderation.security.ModerationAccess;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationCsvExporter;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationService;

import jakarta.validation.Valid;

/**
 * WP09 moderation console (FR-ADM-005). Reads: MODERATOR (own area) and SUPER_ADMIN (read-only); others 403, no token
 * 401. Writes (the decision): MODERATOR only; SUPER_ADMIN read-only (403). ADMIN is NOT in the moderation area. The
 * actor is always the signed-in moderator, never a request value.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/moderation")
@PreAuthorize(ModerationAccess.VIEW)
public class ModerationController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ModerationService moderationService;
    private final ModerationCsvExporter csvExporter;

    public ModerationController(ModerationService moderationService, ModerationCsvExporter csvExporter) {
        this.moderationService = moderationService;
        this.csvExporter = csvExporter;
    }

    @GetMapping
    public ResponseEntity<ModerationPageResponse> queue(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Double minScore,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(moderationService.getQueue(parseStatus(status), parseType(type), minScore, search,
                page, size));
    }

    @GetMapping("/dashboard")
    public ResponseEntity<ModerationDashboardResponse> dashboard() {
        return ResponseEntity.ok(moderationService.dashboard());
    }

    @GetMapping("/export.csv")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Double minScore,
            @RequestParam(required = false) String search) {
        ModerationCsvExporter.Export export = csvExporter.export(currentUserId(), parseStatus(status), parseType(type),
                minScore, search);
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(export.filename()).build().toString())
                .cacheControl(CacheControl.noStore())
                .header("X-Export-Rows", String.valueOf(export.rows()))
                .header("X-Export-Truncated", String.valueOf(export.truncated()))
                .body(export.content());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ModerationCaseDetailResponse> detail(@PathVariable String id) {
        return ResponseEntity.ok(moderationService.getDetail(id));
    }

    @PatchMapping("/{id}")
    @PreAuthorize(ModerationAccess.EDIT)
    public ResponseEntity<ModerationCaseDetailResponse> decide(@PathVariable String id,
                                                               @Valid @RequestBody ModerationDecisionRequest request) {
        return ResponseEntity.ok(moderationService.decide(currentUserId(), id, request));
    }

    private static CaseStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return CaseStatus.valueOf(status.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_STATUS", "Unknown status: " + status);
        }
    }

    private static ContentType parseType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        try {
            return ContentType.valueOf(type.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_TYPE", "Unknown content type: " + type);
        }
    }

    private static String currentUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "User is not authenticated");
        }
        return userId;
    }
}
