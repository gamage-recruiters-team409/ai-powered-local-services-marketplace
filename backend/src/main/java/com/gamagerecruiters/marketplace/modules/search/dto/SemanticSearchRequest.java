package com.gamagerecruiters.marketplace.modules.search.dto;

public record SemanticSearchRequest(
        String query,
        String location,
        int page,
        int size
) {
}
