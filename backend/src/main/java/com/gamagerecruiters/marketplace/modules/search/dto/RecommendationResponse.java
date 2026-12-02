package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.List;

public record RecommendationResponse(
        List<ProviderSearchResult> results,
        String basis
) {
    public RecommendationResponse {
        results = results == null ? List.of() : List.copyOf(results);
    }
}
