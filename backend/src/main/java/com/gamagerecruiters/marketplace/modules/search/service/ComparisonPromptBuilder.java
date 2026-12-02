package com.gamagerecruiters.marketplace.modules.search.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.search.service.ComparisonSummaryService.ComparisonCandidate;

@Component
class ComparisonPromptBuilder {

    static final int MAX_DESCRIPTION_CHARS = 320;
    static final int MAX_NAME_CHARS = 100;

    private static final String INSTRUCTION = """
            Write a neutral comparison of the supplied public service providers. \
            Return only plain text, 3 to 4 short sentences, with no markdown, headings, or lists. \
            Highlight meaningful differences in price, rating, review count, service coverage, and value. \
            Mention a provider by name only when it is supported by the supplied data. \
            Do not invent facts, contact details, guarantees, or availability. \
            If data is missing, say it is not provided. \
            End with a balanced recommendation based on the trade-offs.
            """;
    private static final String CONTEXT =
            "Only public marketplace listing data and provider business names are supplied. "
                    + "No customer names, addresses, phone numbers, or emails are included.";

    private final ObjectMapper objectMapper;

    ComparisonPromptBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    AiGenerationRequest build(List<ComparisonCandidate> candidates) {
        return new AiGenerationRequest(
                AiFeature.COMPARISON_SUMMARY,
                INSTRUCTION + "\n\nProviders:\n" + payload(candidates),
                CONTEXT,
                AiTone.CONCISE,
                AiLength.SHORT);
    }

    private String payload(List<ComparisonCandidate> candidates) {
        List<Map<String, Object>> providers = new ArrayList<>();
        for (ComparisonCandidate candidate : candidates) {
            Map<String, Object> provider = new LinkedHashMap<>();
            provider.put("name", sanitize(candidate.providerName(), MAX_NAME_CHARS));
            provider.put("listingTitle", sanitize(candidate.listingTitle(), MAX_NAME_CHARS));
            provider.put("category", sanitize(candidate.category(), MAX_NAME_CHARS));
            provider.put("description", sanitize(candidate.description(), MAX_DESCRIPTION_CHARS));
            provider.put("startingPrice", candidate.startingPrice());
            provider.put("pricingModel", candidate.pricingModel());
            provider.put("durationMinutes", candidate.durationMinutes());
            provider.put("rating", candidate.rating());
            provider.put("reviewCount", candidate.reviewCount());
            provider.put("city", sanitize(candidate.city(), MAX_NAME_CHARS));
            provider.put("coverageRadiusKm", candidate.coverageRadiusKm());
            providers.add(provider);
        }
        try {
            return objectMapper.writeValueAsString(Map.of("providers", providers));
        } catch (JsonProcessingException failure) {
            return "{\"providers\":[]}";
        }
    }

    static String sanitize(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String redacted = value.replaceAll(
                "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[email]");
        redacted = redacted.replaceAll("(?<!\\d)(?:\\+?\\d[\\d\\s().-]{7,}\\d)(?!\\d)", "[number]");
        redacted = redacted.replaceAll("\\s+", " ").trim();
        if (redacted.isEmpty()) {
            return null;
        }
        if (redacted.length() > maxLength) {
            return redacted.substring(0, maxLength) + "...";
        }
        return redacted;
    }

    static String sanitizeSummary(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value
                .replace("```", " ")
                .replace("**", "")
                .replace("__", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() <= 1200 ? cleaned : cleaned.substring(0, 1200).trim();
    }
}
