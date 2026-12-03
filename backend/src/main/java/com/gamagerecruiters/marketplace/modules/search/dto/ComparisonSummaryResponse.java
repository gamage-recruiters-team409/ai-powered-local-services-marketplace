package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.List;

public record ComparisonSummaryResponse(
        String summary,
        String status,
        List<String> listingIds
) {
    public ComparisonSummaryResponse {
        listingIds = listingIds == null ? List.of() : List.copyOf(listingIds);
    }
}
