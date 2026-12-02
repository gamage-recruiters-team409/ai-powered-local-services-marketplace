package com.gamagerecruiters.marketplace.modules.search.semantic;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticRanking;

@Service
public class ProviderRankingService {

    static final String MODE_RULE = "rule";
    static final String MODE_AI_RERANKED = "ai_reranked";

    private static final int AI_TIMEOUT_SECONDS = 4;
    private static final String CONTEXT = """
            Return only strict JSON with a single key: order. \
            order must be an array of listing ids supplied in the input. \
            No explanations, markdown, extra keys, duplicate ids, or unknown ids.
            """;

    private final AiGateway aiGateway;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final AiExecutionCoordinator executionCoordinator;

    public ProviderRankingService(
            AiGateway aiGateway,
            ObjectMapper objectMapper,
            @Value("${app.ai.ranking.enabled:false}") boolean enabled
    ) {
        this(aiGateway, objectMapper, enabled, AiExecutionCoordinator.withDefaultConcurrency());
    }

    @Autowired
    public ProviderRankingService(
            AiGateway aiGateway,
            ObjectMapper objectMapper,
            @Value("${app.ai.ranking.enabled:false}") boolean enabled,
            AiExecutionCoordinator executionCoordinator
    ) {
        this.aiGateway = aiGateway;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.executionCoordinator = executionCoordinator == null
                ? AiExecutionCoordinator.withDefaultConcurrency()
                : executionCoordinator;
    }

    public RankedResults rankDeterministic(
            List<ProviderSearchResult> results,
            String query,
            BigDecimal maxPrice,
            String location
    ) {
        return buildRuleRanking(results, maxPrice, location).toRankedResults();
    }

    public RankedResults rank(
            List<ProviderSearchResult> results,
            String query,
            BigDecimal maxPrice,
            String location
    ) {
        return rank(results, query, maxPrice, location, null);
    }

    public RankedResults rank(
            List<ProviderSearchResult> results,
            String query,
            BigDecimal maxPrice,
            String location,
            String apiKeyOverride
    ) {
        RuleRanking ruleRanking = buildRuleRanking(results, maxPrice, location);
        List<ProviderSearchResult> ruleOrdered = ruleRanking.results();
        Map<String, String> reasons = ruleRanking.reasons();

        if (!enabled || ruleOrdered.size() < 2) {
            return ruleRanking.toRankedResults();
        }

        List<ProviderSearchResult> aiOrdered = rerankWithAi(ruleOrdered, query, maxPrice, location, apiKeyOverride);
        if (aiOrdered == null) {
            return ruleRanking.toRankedResults();
        }
        Map<String, String> aiReasons = new LinkedHashMap<>(reasons);
        for (String listingId : aiReasons.keySet()) {
            aiReasons.put(listingId, aiReasons.get(listingId) + "; AI order accepted");
        }
        return new RankedResults(aiOrdered, new SemanticRanking(MODE_AI_RERANKED, aiReasons));
    }

    private RuleRanking buildRuleRanking(
            List<ProviderSearchResult> results,
            BigDecimal maxPrice,
            String location
    ) {
        List<ProviderSearchResult> safeResults = results == null ? List.of() : List.copyOf(results);
        List<ScoredResult> scored = new ArrayList<>();
        Map<String, String> reasons = new LinkedHashMap<>();
        for (int index = 0; index < safeResults.size(); index++) {
            ProviderSearchResult result = safeResults.get(index);
            RuleScore ruleScore = ruleScore(result, maxPrice, location);
            scored.add(new ScoredResult(result, ruleScore.score(), index));
            reasons.put(result.listingId(), ruleScore.reason());
        }
        scored.sort((left, right) -> {
            int byScore = Integer.compare(right.score(), left.score());
            return byScore != 0 ? byScore : Integer.compare(left.index(), right.index());
        });
        List<ProviderSearchResult> ruleOrdered = scored.stream().map(ScoredResult::result).toList();
        return new RuleRanking(ruleOrdered, reasons);
    }

    private RuleScore ruleScore(
            ProviderSearchResult result,
            BigDecimal maxPrice,
            String location
    ) {
        int score = 0;
        StringBuilder reason = new StringBuilder("Rule score");

        if (result.verified()) {
            score += 4;
            reason.append("; verified");
        } else {
            reason.append("; verification not confirmed");
        }

        Double rating = result.rating();
        if (rating == null) {
            reason.append("; rating not provided");
        } else {
            if (rating >= 4.0) {
                score += 4;
            } else if (rating >= 3.0) {
                score += 2;
            } else if (rating >= 2.0) {
                score += 1;
            }
            reason.append("; rating ").append(rating);
        }

        BigDecimal amount = result.pricing() == null ? null : result.pricing().amount();
        if (maxPrice != null) {
            if (amount == null) {
                reason.append("; price not provided");
            } else if (amount.compareTo(maxPrice) <= 0) {
                score += 3;
                reason.append("; within budget");
            } else {
                score -= 3;
                reason.append("; over budget");
            }
        }

        boolean locationMatch = matchesLocation(result.location(), location);
        if (location != null && !location.isBlank()) {
            if (locationMatch) {
                score += 2;
                reason.append("; location match");
            } else {
                reason.append("; location not matched");
            }
        }
        if (result.coverageRadiusKm() != null) {
            score += 1;
            reason.append("; coverage radius provided");
        }
        if (result.supported() != null && result.supported().availability()) {
            score += 1;
            reason.append("; availability provided");
        } else {
            reason.append("; availability not provided");
        }
        score = Math.max(0, score);
        return new RuleScore(score, reason.append(" (").append(score).append(')').toString());
    }

    private boolean matchesLocation(String resultLocation, String requestedLocation) {
        if (resultLocation == null || requestedLocation == null || requestedLocation.isBlank()) {
            return false;
        }
        return resultLocation.toLowerCase(Locale.ROOT)
                .contains(requestedLocation.trim().toLowerCase(Locale.ROOT));
    }

    private AiGenerationResult generate(AiGenerationRequest request, String apiKeyOverride) {
        if (apiKeyOverride == null || apiKeyOverride.isBlank()) {
            return aiGateway.generate(request);
        }
        return aiGateway.generate(request, apiKeyOverride);
    }

    private List<ProviderSearchResult> rerankWithAi(
            List<ProviderSearchResult> results,
            String query,
            BigDecimal maxPrice,
            String location,
            String apiKeyOverride
    ) {
        try {
            String payload = objectMapper.writeValueAsString(rankingPayload(results, query, maxPrice, location));
            AiGenerationResult generated = executionCoordinator.execute(
                    Duration.ofSeconds(AI_TIMEOUT_SECONDS),
                    () -> generate(new AiGenerationRequest(
                            AiFeature.SMART_RANKING,
                            payload,
                            CONTEXT,
                            AiTone.CONCISE,
                            AiLength.SHORT), apiKeyOverride));
            List<String> order = parseOrder(generated.content());
            if (order.isEmpty()) {
                return null;
            }
            Set<String> allowedIds = new LinkedHashSet<>();
            Map<String, ProviderSearchResult> byId = new LinkedHashMap<>();
            for (ProviderSearchResult result : results) {
                allowedIds.add(result.listingId());
                byId.put(result.listingId(), result);
            }
            if (!allowedIds.containsAll(order)) {
                return null;
            }
            List<String> finalOrder = new ArrayList<>(order);
            for (String listingId : allowedIds) {
                if (!finalOrder.contains(listingId)) {
                    finalOrder.add(listingId);
                }
            }
            List<ProviderSearchResult> reordered = new ArrayList<>(finalOrder.size());
            for (String listingId : finalOrder) {
                reordered.add(byId.get(listingId));
            }
            return reordered;
        } catch (Exception failure) {
            return null;
        }
    }

    private Map<String, Object> rankingPayload(
            List<ProviderSearchResult> results,
            String query,
            BigDecimal maxPrice,
            String location
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("normalizedQuery", IntentPromptBuilder.sanitizeQuery(query));
        payload.put("maxPrice", maxPrice);
        payload.put("locationProvided", location != null && !location.isBlank());
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (ProviderSearchResult result : results) {
            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("listingId", result.listingId());
            candidate.put("rating", result.rating());
            candidate.put("verified", result.verified());
            candidate.put("price", result.pricing() == null ? null : result.pricing().amount());
            candidate.put("coverageRadiusKm", result.coverageRadiusKm());
            candidate.put("locationMatch", matchesLocation(result.location(), location));
            candidate.put("availabilityProvided", result.supported() != null && result.supported().availability());
            candidates.add(candidate);
        }
        payload.put("candidates", candidates);
        return payload;
    }

    private List<String> parseOrder(String content) {
        JsonNode root;
        try {
            root = objectMapper.readTree(content);
        } catch (Exception failure) {
            return List.of();
        }
        if (root == null || !root.isObject() || root.size() != 1 || !root.has("order")) {
            return List.of();
        }
        JsonNode orderNode = root.get("order");
        if (!orderNode.isArray() || orderNode.isEmpty()) {
            return List.of();
        }
        List<String> order = new ArrayList<>();
        for (JsonNode element : orderNode) {
            if (!element.isTextual() || element.asText().isBlank()) {
                return List.of();
            }
            String listingId = element.asText().trim();
            if (order.contains(listingId)) {
                return List.of();
            }
            order.add(listingId);
        }
        return order;
    }

    public record RankedResults(List<ProviderSearchResult> results, SemanticRanking ranking) {
        public RankedResults {
            results = results == null ? List.of() : List.copyOf(results);
        }
    }

    private record ScoredResult(ProviderSearchResult result, int score, int index) {
    }

    private record RuleScore(int score, String reason) {
    }

    private record RuleRanking(List<ProviderSearchResult> results, Map<String, String> reasons) {
        RankedResults toRankedResults() {
            return new RankedResults(results, new SemanticRanking(MODE_RULE, reasons));
        }
    }
}
