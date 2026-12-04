package com.gamagerecruiters.marketplace.modules.search.controller;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyService;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.search.dto.AiMatchClickRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticRateLimiter;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticSearchService;
import com.gamagerecruiters.marketplace.modules.search.service.SearchAnalyticsService;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/search")
public class SemanticSearchController {

    private final SemanticSearchService semanticSearchService;
    private final SemanticRateLimiter semanticRateLimiter;
    private final AiApiKeyService aiApiKeyService;
    private final SearchAnalyticsService analyticsService;

    public SemanticSearchController(
            SemanticSearchService semanticSearchService,
            SemanticRateLimiter semanticRateLimiter,
            AiApiKeyService aiApiKeyService
    ) {
        this(semanticSearchService, semanticRateLimiter, aiApiKeyService, null);
    }

    @Autowired
    public SemanticSearchController(
            SemanticSearchService semanticSearchService,
            SemanticRateLimiter semanticRateLimiter,
            AiApiKeyService aiApiKeyService,
            ObjectProvider<SearchAnalyticsService> analyticsProvider
    ) {
        this.semanticSearchService = semanticSearchService;
        this.semanticRateLimiter = semanticRateLimiter;
        this.aiApiKeyService = aiApiKeyService;
        this.analyticsService = analyticsProvider == null ? null : analyticsProvider.getIfAvailable();
    }

    @PostMapping("/semantic")
    public SemanticSearchResponse semantic(
            @RequestBody(required = false) SemanticSearchRequest request,
            HttpServletRequest httpRequest
    ) {
        semanticSearchService.validate(request);
        try {
            semanticRateLimiter.check(httpRequest.getRemoteAddr());
        } catch (RateLimitExceededException failure) {
            return semanticSearchService.fallbackSearch(
                    request, SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);
        }
        String userId = CurrentUser.getUserId();
        String apiKeyOverride = userId == null ? null : aiApiKeyService.resolveApiKey(userId);
        long started = System.nanoTime();
        SemanticSearchResponse response = semanticSearchService.search(request, apiKeyOverride);
        if (analyticsService != null) {
            analyticsService.recordSemantic(request, response, (System.nanoTime() - started) / 1_000_000);
        }
        return response;
    }

    @PostMapping("/ai-match-click")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void aiMatchClick(@RequestBody(required = false) AiMatchClickRequest request) {
        if (analyticsService != null) {
            analyticsService.recordAiMatchClick(request);
        }
    }
}
