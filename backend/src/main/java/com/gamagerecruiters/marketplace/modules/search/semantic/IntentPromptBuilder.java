package com.gamagerecruiters.marketplace.modules.search.semantic;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;

@Component
class IntentPromptBuilder {

    static final int MAX_QUERY_CHARS = 120;

    private static final String INSTRUCTION = """
            Extract search intent from the query. Return only strict JSON with keys: \
            normalizedQuery, filters, assumptions, unsupported. \
            filters may contain only category, location, maxPrice, verified, minRating, date. \
            category must be null or exactly one of the allowed category labels copied verbatim. \
            normalizedQuery must be a concise keyword phrase for search, not the full user sentence; \
            remove filler words, location, price, rating, and availability. \
            assumptions and unsupported must always be arrays of strings, even when empty. \
            Do not infer availability dates; date must be null. \
            Do not add explanations, markdown, or unknown keys. Use null for unsupported values.
            """;

    AiGenerationRequest build(String query, List<String> categoryLabels) {
        String safeQuery = sanitizeQuery(query);
        String safeCategories = categoryContext(categoryLabels);
        String context = "Allowed category labels: " + safeCategories
                + ". Supported scalar filters: category, location, maxPrice, verified, minRating. "
                + "Availability date is parsed but unsupported.";
        return new AiGenerationRequest(
                AiFeature.SEMANTIC_SEARCH,
                INSTRUCTION + "\nQuery: " + safeQuery,
                context,
                AiTone.CONCISE,
                AiLength.SHORT);
    }

    static String sanitizeQuery(String query) {
        if (query == null) {
            return "";
        }
        String redacted = query.replaceAll(
                "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[email]");
        redacted = redacted.replaceAll("(?<!\\d)(?:\\+?\\d[\\d\\s().-]{7,}\\d)(?!\\d)", "[number]");
        redacted = redacted.replaceAll("\\s+", " ").trim();
        return redacted.length() > MAX_QUERY_CHARS ? redacted.substring(0, MAX_QUERY_CHARS) : redacted;
    }

    private String categoryContext(List<String> categoryLabels) {
        if (categoryLabels == null || categoryLabels.isEmpty()) {
            return "none";
        }
        List<String> labels = new ArrayList<>();
        for (String label : categoryLabels) {
            if (label == null || label.isBlank()) {
                continue;
            }
            String normalized = label.replaceAll("\\s+", " ").trim();
            if (normalized.length() > 100) {
                normalized = normalized.substring(0, 100);
            }
            labels.add(normalized.toLowerCase(Locale.ROOT));
            if (labels.size() == 40) {
                break;
            }
        }
        return labels.isEmpty() ? "none" : String.join(" | ", labels);
    }
}
