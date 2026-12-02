package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.List;

public record SemanticSearchResponse(
        List<ProviderSearchResult> results,
        int page,
        int size,
        long totalCount,
        SemanticInterpretation interpretation,
        SemanticRanking ranking
) {
    public SemanticSearchResponse {
        results = results == null ? List.of() : List.copyOf(results);
    }
}
