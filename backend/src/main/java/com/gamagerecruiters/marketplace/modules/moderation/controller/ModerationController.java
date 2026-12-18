package com.gamagerecruiters.marketplace.modules.moderation.controller;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.http.CacheControl;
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
import com.gamagerecruiters.marketplace.common.http.ContentDispositionHeaders;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationInsightsResponse;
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

    /**
     * Per-status insights for one Reported-content tab: the by-reason breakdown and the 14-day trend for the cases that
     * match {@code status} plus the same type/score/search filters as the queue. MODERATOR / SUPER_ADMIN (class-level
     * VIEW). Omit {@code status} for an all-statuses view.
     */
    @GetMapping("/insights")
    public ResponseEntity<ModerationInsightsResponse> insights(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Double minScore,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(moderationService.insights(parseStatus(status), parseType(type), minScore, search));
    }

    /**
     * The flagged WP06 message items of the reported-content queue. MODERATOR / SUPER_ADMIN only (class-level VIEW);
     * the underlying WP06 facade requires the same roles, so this is never reachable from the ADMIN area.
     * {@code flagSource} = USER_REPORT|AI|SPAM_RULE and {@code status} = VISIBLE|HIDDEN are optional (omit = all).
     */
    @GetMapping("/flagged-messages")
    public ResponseEntity<ModerationMessagePageResponse> flaggedMessages(
            @RequestParam(required = false) String flagSource,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(moderationService.listFlaggedMessages(
                parseFlagSource(flagSource), parseMessageStatus(status), page, size));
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
                        ContentDispositionHeaders.attachment(export.filename()))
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

    private static FlagSource parseFlagSource(String flagSource) {
        if (flagSource == null || flagSource.isBlank()) {
            return null;
        }
        try {
            return FlagSource.valueOf(flagSource.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_FLAG_SOURCE",
                    "Unknown flag source: " + flagSource);
        }
    }

    private static MessageStatus parseMessageStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return MessageStatus.valueOf(status.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_MESSAGE_STATUS",
                    "Unknown message status: " + status);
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
