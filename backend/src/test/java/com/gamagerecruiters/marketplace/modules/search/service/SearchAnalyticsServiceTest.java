package com.gamagerecruiters.marketplace.modules.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.gamagerecruiters.marketplace.modules.search.dto.AiMatchClickRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticFilters;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticInterpretation;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticRanking;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;

class SearchAnalyticsServiceTest {

    private MongoTemplate mongoTemplate;
    private SearchAnalyticsService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);
        ObjectProvider<MongoTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mongoTemplate);
        service = new SearchAnalyticsService(provider);
    }

    @Test
    @DisplayName("Classic events are anonymised and long queries are truncated")
    void recordsAnonymisedClassicEvent() {
        String longQuery = "q".repeat(250);
        SearchRequest request = new SearchRequest(
                longQuery,
                "Colombo",
                "cat-1",
                new BigDecimal("5000"),
                false,
                "rating",
                1,
                20,
                Set.of("q"),
                new BigDecimal("1000"),
                4.0,
                6.9271,
                79.8612,
                15.0,
                LocalDate.of(2026, 12, 10));
        SearchResponse response = new SearchResponse(List.of(), 1, 20, 12L, List.of());

        service.recordClassic(request, response, 34L);

        ArgumentCaptor<Document> captor = ArgumentCaptor.forClass(Document.class);
        verify(mongoTemplate).insert(captor.capture(), eq(SearchAnalyticsService.COLLECTION));
        Document event = captor.getValue();
        assertThat(event.getString("type")).isEqualTo("CLASSIC");
        assertThat(event.getString("query")).hasSize(200);
        assertThat(event.getString("location")).isEqualTo("Colombo");
        assertThat(event.getBoolean("anonymised")).isTrue();
        assertThat(event.getLong("durationMs")).isEqualTo(34L);
        assertThat(event.getLong("totalCount")).isEqualTo(12L);
        assertThat(event).doesNotContainKeys("userId", "customerId", "providerId");
    }

    @Test
    @DisplayName("Semantic events capture interpretation category and ranking mode")
    void recordsSemanticEvent() {
        SemanticSearchRequest request = new SemanticSearchRequest("urgent electrician", "Kandy", 0, 20);
        SemanticSearchResponse response = new SemanticSearchResponse(
                List.of(),
                0,
                20,
                3L,
                new SemanticInterpretation(
                        "OK",
                        "electrician",
                        new SemanticFilters("cat-electrical", "Kandy", null, false, null, null),
                        List.of(),
                        List.of()),
                new SemanticRanking("AI", Map.of()));

        service.recordSemantic(request, response, 91L);

        ArgumentCaptor<Document> captor = ArgumentCaptor.forClass(Document.class);
        verify(mongoTemplate).insert(captor.capture(), eq(SearchAnalyticsService.COLLECTION));
        Document event = captor.getValue();
        assertThat(event.getString("type")).isEqualTo("AI_SEMANTIC");
        assertThat(event.getString("query")).isEqualTo("urgent electrician");
        assertThat(event.getString("category")).isEqualTo("cat-electrical");
        assertThat(event.getString("rankingMode")).isEqualTo("AI");
        assertThat(event.getBoolean("aiRecommendationShown")).isFalse();
    }

    @Test
    @DisplayName("AI match click events are anonymised and retain the query and provider")
    void recordsAiMatchClickEvent() {
        service.recordAiMatchClick(new AiMatchClickRequest("urgent electrician", "Kandy", "provider-1"));

        ArgumentCaptor<Document> captor = ArgumentCaptor.forClass(Document.class);
        verify(mongoTemplate).insert(captor.capture(), eq(SearchAnalyticsService.COLLECTION));
        Document event = captor.getValue();
        assertThat(event.getString("type")).isEqualTo("AI_MATCH_CLICK");
        assertThat(event.getString("query")).isEqualTo("urgent electrician");
        assertThat(event.getString("location")).isEqualTo("Kandy");
        assertThat(event.getString("providerId")).isEqualTo("provider-1");
        assertThat(event.getBoolean("anonymised")).isTrue();
        assertThat(event).doesNotContainKeys("userId", "customerId");
    }

    @Test
    @DisplayName("AI match clicks require a provider identifier")
    void ignoresAiMatchClickWithoutProviderId() {
        service.recordAiMatchClick(new AiMatchClickRequest("urgent electrician", "Kandy", "  "));

        verify(mongoTemplate, never()).insert(any(Document.class), eq(SearchAnalyticsService.COLLECTION));
    }

    @Test
    @DisplayName("Invalid AI match click payloads are not persisted")
    void ignoresInvalidAiMatchClickPayloads() {
        service.recordAiMatchClick(null);
        service.recordAiMatchClick(new AiMatchClickRequest("  ", "Kandy", "provider-1"));
        service.recordAiMatchClick(new AiMatchClickRequest("q", "Kandy", "p".repeat(121)));

        verify(mongoTemplate, never()).insert(any(Document.class), eq(SearchAnalyticsService.COLLECTION));
    }

    @Test
    @DisplayName("Analytics persistence failures never propagate to search")
    void swallowsPersistenceFailures() {
        doThrow(new RuntimeException("mongo down"))
                .when(mongoTemplate).insert(any(Document.class), eq(SearchAnalyticsService.COLLECTION));
        SearchRequest request = new SearchRequest(null, null, null, null, false, "recommended", 0, 20, Set.of());
        SearchResponse response = new SearchResponse(List.of(), 0, 20, 0L, List.of());

        assertThatCode(() -> service.recordClassic(request, response, 1L)).doesNotThrowAnyException();
    }
}
