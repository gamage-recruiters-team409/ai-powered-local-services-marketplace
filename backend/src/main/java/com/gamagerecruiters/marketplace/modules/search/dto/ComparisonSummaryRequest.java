package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record ComparisonSummaryRequest(List<String> listingIds) {
    public ComparisonSummaryRequest {
        listingIds = listingIds == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(listingIds));
    }
}
