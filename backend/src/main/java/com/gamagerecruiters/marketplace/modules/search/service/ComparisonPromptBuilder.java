package com.gamagerecruiters.marketplace.modules.search.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?<!\\d)(?:\\+?\\d[\\d\\s().-]{7,}\\d)(?!\\d)");
    private static final Pattern URL_PATTERN =
            Pattern.compile("(?i)(?:https?://|www\\.)\\S+");
    private static final Pattern AVAILABILITY_CLAIM_PATTERN =
            Pattern.compile("(?i)\\b(?:available\\s+(?:today|tomorrow|this\\s+week|immediately|now)|open\\s+slots?|free\\s+slots?|next\\s+available)\\b");
    private static final Pattern CURRENCY_AMOUNT_PATTERN =
            Pattern.compile("(?i)(?:LKR|USD|RS\\.?|\\$)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern RATING_CLAIM_PATTERN =
            Pattern.compile("(?i)(?:rated\\s+|rating\\s+(?:of\\s+)?)([0-5](?:\\.[0-9]+)?)|([0-5](?:\\.[0-9]+)?)\\s*(?:/\\s*5|stars?)");

    static boolean isGrounded(String summary, List<ComparisonCandidate> candidates) {
        if (summary == null || summary.isBlank() || candidates == null || candidates.isEmpty()) {
            return false;
        }
        if (EMAIL_PATTERN.matcher(summary).find()
                || PHONE_PATTERN.matcher(summary).find()
                || URL_PATTERN.matcher(summary).find()
                || AVAILABILITY_CLAIM_PATTERN.matcher(summary).find()) {
            return false;
        }

        String lowerSummary = summary.toLowerCase(Locale.ROOT);
        boolean mentionsAnyCandidate = false;
        for (ComparisonCandidate candidate : candidates) {
            if (mentionsCandidate(lowerSummary, candidate.providerName())) {
                mentionsAnyCandidate = true;
                break;
            }
        }
        if (!mentionsAnyCandidate) {
            return false;
        }

        for (String sentence : summary.split("(?<=[.!?])\\s+")) {
            List<ComparisonCandidate> scopedCandidates = mentionedInSentence(sentence, candidates);
            if (!pricesGrounded(sentence, scopedCandidates) || !ratingsGrounded(sentence, scopedCandidates)) {
                return false;
            }
        }

        return true;
    }

    private static List<ComparisonCandidate> mentionedInSentence(
            String sentence,
            List<ComparisonCandidate> allCandidates
    ) {
        String lowerSentence = sentence.toLowerCase(Locale.ROOT);
        List<ComparisonCandidate> mentioned = new ArrayList<>();
        for (ComparisonCandidate candidate : allCandidates) {
            if (mentionsCandidate(lowerSentence, candidate.providerName())) {
                mentioned.add(candidate);
            }
        }
        return mentioned.size() == 1 ? mentioned : allCandidates;
    }

    private static boolean pricesGrounded(String text, List<ComparisonCandidate> candidates) {
        Matcher priceMatcher = CURRENCY_AMOUNT_PATTERN.matcher(text);
        while (priceMatcher.find()) {
            String rawAmount = priceMatcher.group(1).replace(",", "");
            try {
                BigDecimal mentioned = new BigDecimal(rawAmount);
                boolean matched = false;
                for (ComparisonCandidate candidate : candidates) {
                    if (candidate.startingPrice() != null
                            && candidate.startingPrice().compareTo(mentioned) == 0) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return false;
                }
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return true;
    }

    private static boolean ratingsGrounded(String text, List<ComparisonCandidate> candidates) {
        Matcher ratingMatcher = RATING_CLAIM_PATTERN.matcher(text);
        while (ratingMatcher.find()) {
            String rawRating = ratingMatcher.group(1) != null ? ratingMatcher.group(1) : ratingMatcher.group(2);
            try {
                double mentioned = Double.parseDouble(rawRating);
                boolean matched = false;
                for (ComparisonCandidate candidate : candidates) {
                    if (candidate.rating() != null && Math.abs(candidate.rating() - mentioned) < 0.05) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return false;
                }
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return true;
    }

    private static boolean mentionsCandidate(String lowerSummary, String providerName) {
        if (providerName == null || providerName.isBlank()) {
            return false;
        }
        String normalized = providerName.trim().toLowerCase(Locale.ROOT);
        if (lowerSummary.contains(normalized)) {
            return true;
        }
        for (String token : normalized.split("\\s+")) {
            if (token.length() >= 3 && lowerSummary.contains(token)) {
                return true;
            }
        }
        return false;
    }
}
