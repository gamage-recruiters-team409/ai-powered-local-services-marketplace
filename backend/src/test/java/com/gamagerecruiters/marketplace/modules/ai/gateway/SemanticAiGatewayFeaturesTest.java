package com.gamagerecruiters.marketplace.modules.ai.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class SemanticAiGatewayFeaturesTest {

    @Test
    void exposesApprovedFeatureIds() {
        assertThat(AiFeature.SEMANTIC_SEARCH.getFeatureId()).isEqualTo("AI-001");
        assertThat(AiFeature.SEMANTIC_SEARCH.featureId()).isEqualTo("AI-001");
        assertThat(AiFeature.SMART_RANKING.getFeatureId()).isEqualTo("AI-006");
        assertThat(AiFeature.SMART_RANKING.featureId()).isEqualTo("AI-006");
        assertThat(AiFeature.COMPARISON_SUMMARY.getFeatureId()).isEqualTo("FR-CMP-005");
        assertThat(AiFeature.COMPARISON_SUMMARY.featureId()).isEqualTo("FR-CMP-005");
    }

    @Test
    void allowsNewSemanticFeaturesWithoutChangingExistingContract() {
        @SuppressWarnings("unchecked")
        ObjectProvider<AiProviderClient> providerClients = mock(ObjectProvider.class);
        AiProviderClient providerClient = mock(AiProviderClient.class);
        when(providerClients.getIfAvailable()).thenReturn(providerClient);
        when(providerClient.generate(any())).thenReturn(new AiProviderResult("ok", "gemini", "test-model"));
        DefaultAiGateway gateway = new DefaultAiGateway(
                providerClients, "gemini", "test-model", "test-key", 15000L, 4000, 8000);

        for (AiFeature feature : List.of(
                AiFeature.SEMANTIC_SEARCH,
                AiFeature.SMART_RANKING,
                AiFeature.COMPARISON_SUMMARY)) {
            AiGenerationResult result = gateway.generate(new AiGenerationRequest(
                    feature, "input", "context", AiTone.CONCISE, AiLength.SHORT));
            assertThat(result.feature()).isEqualTo(feature);
            assertThat(result.content()).isEqualTo("ok");
        }
    }
}
