package com.gamagerecruiters.marketplace.modules.search.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

public record SearchRequest(
        String q,
        String location,
        String category,
        BigDecimal maxPrice,
        boolean verified,
        String sort,
        int page,
        int size,
        Set<String> presentParams,
        BigDecimal minPrice,
        Integer minRating,
        Double latitude,
        Double longitude,
        Double radiusKm,
        LocalDate availableDate
) {
    public SearchRequest {
        presentParams = presentParams == null ? Set.of() : Set.copyOf(presentParams);
    }

    public SearchRequest(
            String q,
            String location,
            String category,
            BigDecimal maxPrice,
            boolean verified,
            String sort,
            int page,
            int size,
            Set<String> presentParams
    ) {
        this(q, location, category, maxPrice, verified, sort, page, size, presentParams,
                null, null, null, null, null, null);
    }
}
