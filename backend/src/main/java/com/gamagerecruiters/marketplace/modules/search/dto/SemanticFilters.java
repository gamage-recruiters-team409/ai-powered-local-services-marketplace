package com.gamagerecruiters.marketplace.modules.search.dto;

import java.math.BigDecimal;

public record SemanticFilters(
        String category,
        String location,
        BigDecimal maxPrice,
        boolean verified,
        Integer minRating,
        String date
) {
    public static SemanticFilters empty() {
        return new SemanticFilters(null, null, null, false, null, null);
    }
}
