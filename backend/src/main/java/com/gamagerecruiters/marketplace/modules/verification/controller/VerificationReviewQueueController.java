
package com.gamagerecruiters.marketplace.modules.verification.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationReviewQueueItemResponse;
import com.gamagerecruiters.marketplace.modules.verification.service.VerificationReviewQueueService;

/**
 * Read-only review queue for the WP02 Admin frontend.
 *
 * Separate controller keeps the existing verification
 * administration controller and its tests unchanged.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/provider-verifications")
public class VerificationReviewQueueController {

    private final VerificationReviewQueueService verificationReviewQueueService;

    public VerificationReviewQueueController(
            VerificationReviewQueueService verificationReviewQueueService
    ) {
        this.verificationReviewQueueService = verificationReviewQueueService;
    }

    /**
     * ADMIN and authorized SUPER_ADMIN viewers may read.
     * Other administrative roles are denied by the
     * existing Admin access policy.
     *
     * GET /api/v1/admin/provider-verifications/review-queue
     */
    @GetMapping("/review-queue")
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'ADMIN')")
    public ResponseEntity<List<AdminVerificationReviewQueueItemResponse>>
    getReviewQueue() {

        return ResponseEntity.ok(
                verificationReviewQueueService.getReviewQueue()
        );
    }
}
