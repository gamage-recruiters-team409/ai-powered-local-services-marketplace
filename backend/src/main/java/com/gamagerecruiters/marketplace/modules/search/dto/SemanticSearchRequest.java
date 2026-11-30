package com.gamagerecruiters.marketplace.modules.search.dto;

public record SemanticSearchRequest(
        String query,
        String location,
        Integer page,
        Integer size
) {
    public static final int DEFAULT_SIZE = 20;

    public SemanticSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? DEFAULT_SIZE : size;
    }
}
