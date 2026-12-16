package com.gamagerecruiters.marketplace.modules.search.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.listing.service.CategoryLookupPort;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchSupportedFlags;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;
import com.gamagerecruiters.marketplace.modules.search.service.SearchService;

class SemanticSearchServiceTest {

    private AiGateway aiGateway;
    private SearchService searchService;
    private ObjectProvider<CategoryLookupPort> categoryProvider;
    private SemanticSearchService service;

    @BeforeEach
    void setUp() {
        aiGateway = mock(AiGateway.class);
        searchService = mock(SearchService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<CategoryLookupPort> provider = mock(ObjectProvider.class);
        categoryProvider = provider;
        CategoryLookupPort categoryLookupPort = mock(CategoryLookupPort.class);
        when(categoryProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategoryLookupPort.CategorySnapshot("cat-electric", "Electrical", null, true, null)));
        service = new SemanticSearchService(
                aiGateway,
                searchService,
                new IntentPromptBuilder(),
                new IntentExtractionParser(new ObjectMapper()),
                categoryProvider,
                new ProviderRankingService(aiGateway, new ObjectMapper(), false),
                1);
    }

    @Test
    void appliesExtractedFiltersAndForcesApprovedProviders() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {
                  "normalizedQuery": "cheap electrician colombo",
                  "filters": {
                    "category": "Electrical",
                    "location": "ignored model value",
                    "maxPrice": 5000,
                    "verified": false,
                    "date": "2026-12-01"
                  },
                  "assumptions": ["Used category catalog"],
                  "unsupported": []
                }
                """));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", 4.6)), 0, 12, 1L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest(
                "plumber near me", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_APPLIED);
        assertThat(response.interpretation().normalizedQuery()).isEqualTo("cheap electrician colombo");
        assertThat(response.interpretation().filters().category()).isEqualTo("Electrical");
        assertThat(response.interpretation().filters().location()).isEqualTo("Colombo");
        assertThat(response.interpretation().filters().maxPrice()).isEqualByComparingTo("5000");
        assertThat(response.interpretation().filters().verified()).isTrue();
        assertThat(response.interpretation().filters().date()).isEqualTo("2026-12-01");
        assertThat(response.interpretation().assumptions()).contains("Location was taken from the search form.");
        assertThat(response.interpretation().unsupported()).contains("distance/radius", "availability date");
        assertThat(response.results()).extracting(ProviderSearchResult::listingId).containsExactly("listing-1");
        assertThat(response.ranking().mode()).isEqualTo("rule");
        assertThat(response.ranking().reasonsById()).containsKey("listing-1");
        assertThat(response.ranking().reasonsById().get("listing-1")).contains("availability not provided");

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService).search(captor.capture());
        SearchRequest delegated = captor.getValue();
        assertThat(delegated.q()).isEqualTo("cheap electrician colombo");
        assertThat(delegated.location()).isEqualTo("Colombo");
        assertThat(delegated.category()).isEqualTo("cat-electric");
        assertThat(delegated.verified()).isTrue();
        assertThat(delegated.sort()).isEqualTo("recommended");
    }

    @Test
    void fallsBackWhenAiIsNotConfigured() {
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.NOT_CONFIGURED, "not configured"));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", null)), 0, 12, 1L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest(
                "jane@example.com needs a plumber 0771234567", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.interpretation().normalizedQuery())
                .doesNotContain("jane@example.com", "0771234567")
                .contains("[email]", "[number]");
        assertThat(response.interpretation().filters().verified()).isTrue();
        assertThat(response.interpretation().filters().location()).isEqualTo("Colombo");
        assertThat(response.results()).hasSize(1);
    }

    @Test
    void fallbackSimplifiesNaturalLanguageAndInfersCategoryWhenAiUnavailable() {
        CategoryLookupPort categoryLookupPort = mock(CategoryLookupPort.class);
        when(categoryProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategoryLookupPort.CategorySnapshot("cat-plumbing", "Plumbing", null, true, null)));
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.NOT_CONFIGURED, "not configured"));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-plumbing", null)), 0, 12, 1L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest(
                "I need someone to fix a leaking pipe plumber", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.totalCount()).isEqualTo(1L);
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService).search(captor.capture());
        // Category inferred => category filter set; query simplified to meaningful words (filler removed).
        // Category token removed from q because categoryId already carries that constraint.
        assertThat(captor.getValue().q()).isEqualTo("fix leaking pipe");
        assertThat(captor.getValue().category()).isEqualTo("cat-plumbing");
        assertThat(response.interpretation().filters().category()).isEqualTo("Plumbing");
        assertThat(response.interpretation().normalizedQuery()).isEqualTo("fix leaking pipe");
        assertThat(response.interpretation().assumptions())
                .contains("Category was inferred from the search text.");
    }

    @Test
    void timeoutFallsBackWithoutError() {
        // Configure a 1s timeout so a slow AI parse triggers fallback deterministically.
        SemanticSearchService timeoutService = new SemanticSearchService(
                aiGateway,
                searchService,
                new IntentPromptBuilder(),
                new IntentExtractionParser(new ObjectMapper()),
                categoryProvider,
                new ProviderRankingService(aiGateway, new ObjectMapper(), false),
                1);
        when(aiGateway.generate(any())).thenAnswer(invocation -> {
            Thread.sleep(1500);
            return generated("{\"normalizedQuery\":\"plumber\"}");
        });
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(), 0, 12, 0L, List.of()));

        SemanticSearchResponse response = timeoutService.search(new SemanticSearchRequest(
                "I need someone to fix a leaking pipe plumber", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.totalCount()).isEqualTo(0L);
        assertThat(response.results()).isNotNull();
    }

    @Test
    void fallbackRetriesOriginalQueryWhenSimplifiedQueryReturnsNoResults() {
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.NOT_CONFIGURED, "not configured"));
        when(searchService.search(any())).thenAnswer(invocation -> {
            SearchRequest request = invocation.getArgument(0);
            // Simplified query returns nothing; original query returns a result.
            if ("I need someone to fix a leaking pipe plumber".equals(request.q())) {
                return new SearchResponse(List.of(result("listing-plumbing", null)), 0, 12, 1L, List.of());
            }
            return new SearchResponse(List.of(), 0, 12, 0L, List.of());
        });

        SemanticSearchResponse response = service.search(new SemanticSearchRequest(
                "I need someone to fix a leaking pipe plumber", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.totalCount()).isEqualTo(1L);
        assertThat(response.interpretation().normalizedQuery())
                .isEqualTo("I need someone to fix a leaking pipe plumber");
        assertThat(response.interpretation().assumptions())
                .contains("Original query text was used after simplified search returned no results.");
    }

    @Test
    void keywordOnlyFallbackForwardsCategoryNameQueryToSearchContract() {
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.NOT_CONFIGURED, "not configured"));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-plumbing", null)), 0, 12, 1L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest(
                "Plumbing", null, 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.totalCount()).isEqualTo(1L);
        assertThat(response.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-plumbing");
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService).search(captor.capture());
        assertThat(captor.getValue().q()).isEqualTo("Plumbing");
        assertThat(captor.getValue().category()).isNull();
    }

    @Test
    void mapsGatewayRateLimitToRateLimitedFallback() {
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "rate limited"));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(), 0, 12, 0L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest("plumber", null, 0, 12));

        assertThat(response.interpretation().status())
                .isEqualTo(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);
    }

    @Test
    void fallsBackWhenAiExceedsConfiguredTimeout() {
        when(aiGateway.generate(any())).thenAnswer(invocation -> {
            Thread.sleep(1500L);
            return generated("{\"normalizedQuery\":\"late\"}");
        });
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(), 0, 12, 0L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest("plumber", null, 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
    }

    @Test
    void filtersByProviderRatingWhenModelExtractsMinRating() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {
                  "normalizedQuery": "top rated plumber",
                  "filters": {"minRating": 4.5}
                }
                """));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", 4.6), result("listing-2", 4.2)), 0, 24, 2L, List.of()));

        SemanticSearchResponse response = service.search(new SemanticSearchRequest("good plumber", null, 0, 12));

        assertThat(response.totalCount()).isEqualTo(1L);
        assertThat(response.results()).extracting(ProviderSearchResult::listingId).containsExactly("listing-1");
        assertThat(response.interpretation().filters().minRating()).isEqualTo(4.5);
    }

    @Test
    void rejectsInvalidCallerInputBeforeCallingAiOrSearch() {
        assertThatThrownBy(() -> service.search(new SemanticSearchRequest("", null, 0, 12)))
                .isInstanceOf(ApiException.class)
                .satisfies(exception -> {
                    ApiException apiException = (ApiException) exception;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiException.getErrorCode()).isEqualTo("INVALID_QUERY");
                });
        assertThatThrownBy(() -> service.search(new SemanticSearchRequest("plumber", null, -1, 12)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.search(new SemanticSearchRequest("plumber", null, 0, 25)))
                .isInstanceOf(ApiException.class);

        verifyNoInteractions(aiGateway, searchService);
    }

    @Test
    void rateLimitFallbackUsesKeywordSearchWithoutCallingAi() {
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", null)), 0, 20, 1L, List.of()));

        SemanticSearchResponse response = service.fallbackSearch(
                new SemanticSearchRequest("plumber", "Colombo", 0, 20),
                SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);

        assertThat(response.interpretation().status())
                .isEqualTo(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);
        assertThat(response.interpretation().normalizedQuery()).isEqualTo("plumber");
        assertThat(response.interpretation().filters().location()).isEqualTo("Colombo");
        assertThat(response.interpretation().filters().verified()).isTrue();
        assertThat(response.results()).hasSize(1);
        verifyNoInteractions(aiGateway);
    }

    @Test
    void rateLimitFallbackRemainsDeterministicEvenWhenAiRankingIsEnabled() {
        SemanticSearchService rankingEnabledService = new SemanticSearchService(
                aiGateway,
                searchService,
                new IntentPromptBuilder(),
                new IntentExtractionParser(new ObjectMapper()),
                categoryProvider,
                new ProviderRankingService(aiGateway, new ObjectMapper(), true),
                1
        );
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", 3.2), result("listing-2", 4.9)), 0, 20, 2L, List.of()));

        SemanticSearchResponse response = rankingEnabledService.fallbackSearch(
                new SemanticSearchRequest("plumber", "Colombo", 0, 20),
                SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);

        assertThat(response.interpretation().status())
                .isEqualTo(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);
        assertThat(response.ranking().mode()).isEqualTo("rule");
        assertThat(response.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-1");
        verifyNoInteractions(aiGateway);
    }

    @Test
    void rateLimitedIntentExtractionSkipsAiRerankingAndKeepsDeterministicResults() {
        SemanticSearchService rankingEnabledService = new SemanticSearchService(
                aiGateway,
                searchService,
                new IntentPromptBuilder(),
                new IntentExtractionParser(new ObjectMapper()),
                categoryProvider,
                new ProviderRankingService(aiGateway, new ObjectMapper(), true),
                1
        );
        when(aiGateway.generate(any()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "429"));
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(result("listing-1", 3.1), result("listing-2", 4.8)), 0, 20, 2L, List.of()));

        SemanticSearchResponse response = rankingEnabledService.search(
                new SemanticSearchRequest("plumber", "Colombo", 0, 20));

        assertThat(response.interpretation().status())
                .isEqualTo(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED);
        assertThat(response.ranking().mode()).isEqualTo("rule");
        assertThat(response.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-1");
        verify(aiGateway).generate(any());
    }

    @Test
    void successfulAiInterpretationPreservesKeywordConstraintsWhenNoResultsMatch() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {
                  "normalizedQuery": "emergency rewiring",
                  "filters": {"category": "Electrical", "location": "Colombo", "maxPrice": 5000, "minRating": 4.0}
                }
                """));
        when(searchService.search(any())).thenReturn(new SearchResponse(List.of(), 0, 12, 0L, List.of()));

        SemanticSearchResponse response = service.search(
                new SemanticSearchRequest("urgent electrical emergency rewiring", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_APPLIED);
        assertThat(response.interpretation().normalizedQuery()).isEqualTo("emergency rewiring");
        assertThat(response.totalCount()).isEqualTo(0L);
        assertThat(response.interpretation().assumptions())
                .doesNotContain("Original query text was used after simplified search returned no results.")
                .doesNotContain("Keyword text was too narrow; the matched category was used instead.");
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService, times(1)).search(captor.capture());
        SearchRequest executed = captor.getValue();
        assertThat(executed.q()).isEqualTo("emergency rewiring");
        assertThat(executed.category()).isEqualTo("cat-electric");
        assertThat(executed.location()).isEqualTo("Colombo");
        assertThat(executed.maxPrice()).isEqualByComparingTo("5000");
        assertThat(executed.verified()).isTrue();
    }

    @Test
    void aiUnavailableFallbackPerformsControlledCategoryRelaxationAndUpdatesInterpretation() {
        when(aiGateway.generate(any())).thenThrow(
                new AiGatewayException(AiGatewayErrorCode.NOT_CONFIGURED, "not configured"));
        when(searchService.search(any())).thenAnswer(invocation -> {
            SearchRequest req = invocation.getArgument(0);
            if (req.q() == null && "cat-electric".equals(req.category())) {
                return new SearchResponse(List.of(result("listing-electric", 4.5)), 0, 12, 1L, List.of());
            }
            return new SearchResponse(List.of(), 0, 12, 0L, List.of());
        });

        SemanticSearchResponse response = service.search(
                new SemanticSearchRequest("emergency rewiring electrical", "Colombo", 0, 12));

        assertThat(response.interpretation().status()).isEqualTo(SemanticSearchService.STATUS_FALLBACK);
        assertThat(response.totalCount()).isEqualTo(1L);
        assertThat(response.interpretation().normalizedQuery()).isNull();
        assertThat(response.interpretation().filters().category()).isEqualTo("Electrical");
        assertThat(response.interpretation().filters().location()).isEqualTo("Colombo");
        assertThat(response.interpretation().filters().verified()).isTrue();
        assertThat(response.interpretation().assumptions())
                .contains("Keyword text was too narrow; the matched category was used instead.");
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService, org.mockito.Mockito.atLeast(2)).search(captor.capture());
        SearchRequest last = captor.getValue();
        assertThat(last.q()).isNull();
        assertThat(last.category()).isEqualTo("cat-electric");
        assertThat(last.location()).isEqualTo("Colombo");
        assertThat(last.verified()).isTrue();
    }

    private AiGenerationResult generated(String content) {
        return new AiGenerationResult(content, AiFeature.SEMANTIC_SEARCH, "gemini", "test-model");
    }

    private ProviderSearchResult result(String listingId, Double rating) {
        return new ProviderSearchResult(
                "user-1",
                "profile-1",
                listingId,
                "Ada Plumbing",
                null,
                true,
                rating,
                rating == null ? 0L : 2L,
                "Plumbing",
                "Description",
                "Colombo",
                null,
                null,
                SearchSupportedFlags.NONE
        );
    }
}
