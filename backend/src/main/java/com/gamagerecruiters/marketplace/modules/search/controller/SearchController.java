package com.gamagerecruiters.marketplace.modules.search.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.search.dto.RecommendationResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.service.RecommendationService;
import com.gamagerecruiters.marketplace.modules.search.service.SearchAnalyticsService;
import com.gamagerecruiters.marketplace.modules.search.service.SearchService;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/search")
public class SearchController {

    private final SearchService searchService;
    private final RecommendationService recommendationService;
    private final SearchAnalyticsService analyticsService;

    public SearchController(SearchService searchService) {
        this(searchService, null, null);
    }

    @Autowired
    public SearchController(
            SearchService searchService,
            ObjectProvider<RecommendationService> recommendationProvider,
            ObjectProvider<SearchAnalyticsService> analyticsProvider
    ) {
        this.searchService = searchService;
        this.recommendationService = recommendationProvider == null
                ? null
                : recommendationProvider.getIfAvailable();
        this.analyticsService = analyticsProvider == null ? null : analyticsProvider.getIfAvailable();
    }

    @GetMapping("/recommendations")
    public RecommendationResponse recommendations() {
        String userId = CurrentUser.getUserId();
        if (recommendationService == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RECOMMENDATIONS_UNAVAILABLE",
                    "Recommendations are temporarily unavailable");
        }
        return recommendationService.recommend(userId);
    }

    @GetMapping
    public SearchResponse search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Integer minRating,
            @RequestParam(required = false) Double latitude,
            @RequestParam(required = false) Double longitude,
            @RequestParam(required = false) Double radiusKm,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate availableDate,
            @RequestParam(required = false, defaultValue = "false") boolean verified,
            @RequestParam(required = false, defaultValue = "recommended") String sort,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam MultiValueMap<String, String> allParams
    ) {
        Set<String> presentParams = allParams == null
                ? Set.of()
                : new LinkedHashSet<>(allParams.keySet());
        SearchRequest request = new SearchRequest(
                q,
                location,
                category,
                maxPrice,
                verified,
                sort,
                page,
                size,
                presentParams,
                minPrice,
                minRating,
                latitude,
                longitude,
                radiusKm,
                availableDate
        );
        long started = System.nanoTime();
        SearchResponse response = searchService.search(request);
        if (analyticsService != null) {
            analyticsService.recordClassic(request, response, (System.nanoTime() - started) / 1_000_000);
        }
        return response;
    }
}
