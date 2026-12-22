package com.gamagerecruiters.marketplace.modules.ai.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiDisputeSummaryRequest;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiDisputeSummaryResponse;
import com.gamagerecruiters.marketplace.modules.ai.service.AiDisputeSummaryService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.dispute.security.DisputeAccess;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/ai/disputes")
@PreAuthorize(DisputeAccess.ADMIN_AREA_VIEW)
public class AiDisputeController {

    private final AiDisputeSummaryService disputeSummaryService;

    public AiDisputeController(AiDisputeSummaryService disputeSummaryService) {
        this.disputeSummaryService = disputeSummaryService;
    }

    @PostMapping("/{disputeId}/summary")
    public ResponseEntity<AiDisputeSummaryResponse> summarizeDispute(
            @PathVariable String disputeId,
            @RequestBody(required = false) AiDisputeSummaryRequest request
    ) {
        String actorId = CurrentUser.getUserId();
        if (actorId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "User is not authenticated");
        }
        Role actorRole = CurrentUser.getRole();
        boolean regenerate = request != null && request.regenerate();
        AiDisputeSummaryResponse response = disputeSummaryService.summarizeDispute(disputeId, actorId, actorRole, regenerate);
        return ResponseEntity.ok(response);
    }
}
