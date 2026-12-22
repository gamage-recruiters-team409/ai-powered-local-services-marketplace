package com.gamagerecruiters.marketplace.modules.search.service;

import java.util.Date;

import org.bson.Document;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.search.dto.AiMatchClickRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;

@Service
public class SearchAnalyticsService {

    static final String COLLECTION = "search_analytics";
    private static final int MAX_QUERY_LENGTH = 200;
    private static final int MAX_PROVIDER_ID_LENGTH = 120;

    private final MongoTemplate mongoTemplate;

    public SearchAnalyticsService(ObjectProvider<MongoTemplate> mongoTemplateProvider) {
        this.mongoTemplate = mongoTemplateProvider == null ? null : mongoTemplateProvider.getIfAvailable();
    }

    public void recordClassic(SearchRequest request, SearchResponse response, long durationMs) {
        if (mongoTemplate == null || request == null || response == null) {
            return;
        }
        Document event = base("CLASSIC", request.q(), request.location(), durationMs);
        event.put("category", request.category());
        event.put("minPrice", request.minPrice());
        event.put("maxPrice", request.maxPrice());
        event.put("minRating", request.minRating());
        event.put("availableDate", request.availableDate() == null ? null : request.availableDate().toString());
        event.put("sort", request.sort());
        event.put("page", request.page());
        event.put("size", request.size());
        event.put("resultCount", response.results() == null ? 0 : response.results().size());
        event.put("totalCount", response.totalCount());
        insert(event);
    }

    public void recordSemantic(
            SemanticSearchRequest request,
            SemanticSearchResponse response,
            long durationMs
    ) {
        if (mongoTemplate == null || request == null || response == null) {
            return;
        }
        Document event = base("AI_SEMANTIC", request.query(), request.location(), durationMs);
        event.put("page", request.page());
        event.put("size", request.size());
        event.put("resultCount", response.results() == null ? 0 : response.results().size());
        event.put("totalCount", response.totalCount());
        event.put("category", response.interpretation() == null || response.interpretation().filters() == null
                ? null
                : response.interpretation().filters().category());
        event.put("rankingMode", response.ranking() == null ? null : response.ranking().mode());
        event.put("aiRecommendationShown", response.results() != null && !response.results().isEmpty());
        insert(event);
    }

    public void recordAiMatchClick(AiMatchClickRequest request) {
        if (mongoTemplate == null || request == null) {
            return;
        }
        String query = normalize(request.query());
        String providerId = normalizeProviderId(request.providerId());
        if (query == null || providerId == null) {
            return;
        }
        Document event = base("AI_MATCH_CLICK", query, request.location(), 0L);
        event.put("providerId", providerId);
        insert(event);
    }

    private static Document base(String type, String query, String location, long durationMs) {
        Document event = new Document("type", type)
                .append("query", normalize(query))
                .append("location", normalize(location))
                .append("durationMs", Math.max(0, durationMs))
                .append("anonymised", true)
                .append("createdAt", new Date());
        return event;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= MAX_QUERY_LENGTH ? trimmed : trimmed.substring(0, MAX_QUERY_LENGTH);
    }

    private static String normalizeProviderId(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_PROVIDER_ID_LENGTH) {
            return null;
        }
        return trimmed;
    }

    private void insert(Document event) {
        try {
            mongoTemplate.insert(event, COLLECTION);
        } catch (RuntimeException ignored) {
            // Analytics must never break search.
        }
    }
}
