package com.gamagerecruiters.marketplace.modules.moderation.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.moderation.dto.CreateReportRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ReportAcknowledgementResponse;
import com.gamagerecruiters.marketplace.modules.moderation.security.ModerationAccess;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationService;

import jakarta.validation.Valid;

/**
 * Content reporting (FR-ADM-005). Any signed-in platform user (customer or provider) can report content; the report
 * opens a PENDING moderation case and attaches an advisory AI-004 score. 409 when the reporter already has an open
 * report on that content; no token 401; other principals 403.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/reports")
@PreAuthorize(ModerationAccess.REPORTER)
public class ReportController {

    private final ModerationService moderationService;

    public ReportController(ModerationService moderationService) {
        this.moderationService = moderationService;
    }

    @PostMapping
    public ResponseEntity<ReportAcknowledgementResponse> report(@Valid @RequestBody CreateReportRequest request) {
        ReportAcknowledgementResponse created = moderationService.report(currentUserId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    private static String currentUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "User is not authenticated");
        }
        return userId;
    }
}
