package com.gamagerecruiters.marketplace.modules.search.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.PublicPricingResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchSupportedFlags;

class ProviderRankingServiceTest {

    private AiGateway aiGateway;
    private ObjectMapper objectMapper;
    private List<ProviderSearchResult> results;

    @BeforeEach
    void setUp() {
        aiGateway = mock(AiGateway.class);
        objectMapper = new ObjectMapper();
        results = List.of(
                result("listing-1", "Ada Plumbing", 3.0, true, "6000", "Kandy", 5),
                result("listing-2", "Colombo Services", 4.8, true, "4000", "Colombo 07", 10),
                result("listing-3", "Budget Cleaners", 3.5, false, "4500", "Colombo", null));
    }

    @Test
    void ruleRankingUsesOnlySafeSignalsAndExplainsAvailability() {
        ProviderRankingService service = new ProviderRankingService(aiGateway, objectMapper, false);

        ProviderRankingService.RankedResults ranked = service.rank(
                results, "plumber", new BigDecimal("5000"), "Colombo");

        assertThat(ranked.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-3", "listing-1");
        assertThat(ranked.ranking().mode()).isEqualTo("rule");
        assertThat(ranked.ranking().reasonsById().get("listing-1"))
                .contains("over budget", "coverage radius provided", "availability not provided");
        assertThat(ranked.ranking().reasonsById().get("listing-2"))
                .contains("within budget", "location match", "availability not provided");
        verifyNoInteractions(aiGateway);
    }

    @Test
    void aiRerankMayOnlyReorderReturnedIdsAndAppendsMissingIds() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {"order":["listing-1","listing-2"]}
                """));
        ProviderRankingService service = new ProviderRankingService(aiGateway, objectMapper, true);

        ProviderRankingService.RankedResults ranked = service.rank(
                results, "jane@example.com needs a plumber 0771234567", new BigDecimal("5000"), "Colombo");

        assertThat(ranked.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-1", "listing-2", "listing-3");
        assertThat(ranked.ranking().mode()).isEqualTo("ai_reranked");
        assertThat(ranked.ranking().reasonsById().get("listing-1")).contains("AI order accepted");

        ArgumentCaptor<AiGenerationRequest> captor = ArgumentCaptor.forClass(AiGenerationRequest.class);
        verify(aiGateway).generate(captor.capture());
        AiGenerationRequest request = captor.getValue();
        assertThat(request.feature()).isEqualTo(AiFeature.SMART_RANKING);
        assertThat(request.input())
                .doesNotContain("Ada Plumbing", "Colombo Services", "Budget Cleaners")
                .doesNotContain("jane@example.com", "0771234567", "Colombo 07")
                .contains("listingId", "rating", "verified", "price");
    }

    @Test
    void unknownAiListingIdKeepsRuleRanking() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {"order":["listing-1","unknown-listing"]}
                """));
        ProviderRankingService service = new ProviderRankingService(aiGateway, objectMapper, true);

        ProviderRankingService.RankedResults ranked = service.rank(
                results, "plumber", new BigDecimal("5000"), "Colombo");

        assertThat(ranked.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-3", "listing-1");
        assertThat(ranked.ranking().mode()).isEqualTo("rule");
    }

    @Test
    void malformedAiPayloadKeepsRuleRankingWithoutExposingOutput() {
        when(aiGateway.generate(any())).thenReturn(generated("""
                {"order":"listing-1","explanation":"secret model output"}
                """));
        ProviderRankingService service = new ProviderRankingService(aiGateway, objectMapper, true);

        ProviderRankingService.RankedResults ranked = service.rank(
                results, "plumber", new BigDecimal("5000"), "Colombo");

        assertThat(ranked.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-3", "listing-1");
        assertThat(ranked.ranking().mode()).isEqualTo("rule");
        assertThat(ranked.ranking().reasonsById().values())
                .noneMatch(reason -> reason.contains("secret model output"));
    }

    private AiGenerationResult generated(String content) {
        return new AiGenerationResult(content, AiFeature.SMART_RANKING, "gemini", "test-model");
    }

    private ProviderSearchResult result(
            String listingId,
            String displayName,
            Double rating,
            boolean verified,
            String price,
            String location,
            Integer coverageRadiusKm
    ) {
        return new ProviderSearchResult(
                "user-" + listingId,
                "profile-" + listingId,
                listingId,
                displayName,
                null,
                verified,
                rating,
                2L,
                "Electrical",
                "Description",
                location,
                new PublicPricingResponse(new BigDecimal(price), null, null, null, null),
                coverageRadiusKm,
                SearchSupportedFlags.NONE
        );
    }
}
