package com.gamagerecruiters.marketplace.modules.ai.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionRequest;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionResponse;
import com.gamagerecruiters.marketplace.modules.ai.service.AiListingDescriptionService;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;

import jakarta.validation.Valid;

/**
 * Controller for AI listing assistant operations (AI-003).
 *
 * Security:
 * - Strictly restricted to PROVIDER role via {@code @PreAuthorize("hasRole('PROVIDER')")}.
 * - CUSTOMER, ADMIN, SUPER_ADMIN, and unauthenticated callers are rejected.
 * - Authenticated provider ID is extracted exclusively from CurrentUser.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/ai/listings")
public class AiListingController {

    private final AiListingDescriptionService listingDescriptionService;

    public AiListingController(AiListingDescriptionService listingDescriptionService) {
        this.listingDescriptionService = listingDescriptionService;
    }

    @PostMapping("/description")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<AiListingDescriptionResponse> generateDescription(
            @Valid @RequestBody AiListingDescriptionRequest request
    ) {
        String providerId = CurrentUser.getUserId();
        AiListingDescriptionResponse response = listingDescriptionService.generateDescription(providerId, request);
        return ResponseEntity.ok(response);
    }
}
