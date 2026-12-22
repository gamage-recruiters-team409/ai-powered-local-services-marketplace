package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.Map;

public record SemanticRanking(
        String mode,
        Map<String, String> reasonsById
) {
    public SemanticRanking {
        reasonsById = reasonsById == null ? Map.of() : Map.copyOf(reasonsById);
    }
}
