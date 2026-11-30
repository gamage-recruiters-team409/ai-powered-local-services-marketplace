package com.gamagerecruiters.marketplace.modules.search.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticRateLimiter;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticSearchService;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/search")
public class SemanticSearchController {

    private final SemanticSearchService semanticSearchService;
    private final SemanticRateLimiter semanticRateLimiter;

    public SemanticSearchController(
            SemanticSearchService semanticSearchService,
            SemanticRateLimiter semanticRateLimiter
    ) {
        this.semanticSearchService = semanticSearchService;
        this.semanticRateLimiter = semanticRateLimiter;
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
        return semanticSearchService.search(request);
    }
}
