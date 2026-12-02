package com.gamagerecruiters.marketplace.modules.search.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyService;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticRateLimiter;
import com.gamagerecruiters.marketplace.modules.search.service.ComparisonSummaryService;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/search")
public class ComparisonSummaryController {

    private final ComparisonSummaryService comparisonSummaryService;
    private final SemanticRateLimiter rateLimiter;
    private final AiApiKeyService aiApiKeyService;

    public ComparisonSummaryController(
            ComparisonSummaryService comparisonSummaryService,
            SemanticRateLimiter rateLimiter,
            AiApiKeyService aiApiKeyService
    ) {
        this.comparisonSummaryService = comparisonSummaryService;
        this.rateLimiter = rateLimiter;
        this.aiApiKeyService = aiApiKeyService;
    }

    @PostMapping("/comparison-summary")
    public ComparisonSummaryResponse summarize(
            @RequestBody(required = false) ComparisonSummaryRequest request,
            HttpServletRequest httpRequest
    ) {
        comparisonSummaryService.validate(request);
        try {
            rateLimiter.check(httpRequest.getRemoteAddr());
        } catch (RateLimitExceededException failure) {
            return comparisonSummaryService.fallback(
                    request, ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED);
        }
        String userId = CurrentUser.getUserId();
        String apiKeyOverride = userId == null ? null : aiApiKeyService.resolveApiKey(userId);
        return comparisonSummaryService.summarize(request, apiKeyOverride);
    }
}
