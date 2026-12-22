package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.List;

public record SemanticInterpretation(
        String status,
        String normalizedQuery,
        SemanticFilters filters,
        List<String> assumptions,
        List<String> unsupported
) {
    public SemanticInterpretation {
        assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
        unsupported = unsupported == null ? List.of() : List.copyOf(unsupported);
    }
}
