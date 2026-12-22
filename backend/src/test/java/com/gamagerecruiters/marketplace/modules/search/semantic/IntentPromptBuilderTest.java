package com.gamagerecruiters.marketplace.modules.search.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;

class IntentPromptBuilderTest {

    private final IntentPromptBuilder builder = new IntentPromptBuilder();

    @Test
    void usesConstrainedQueryAndStaticCategoryContext() {
        String longQuery = "x".repeat(200);

        AiGenerationRequest request = builder.build(longQuery, List.of("Electrical", "Plumbing"));

        assertThat(request.feature()).isEqualTo(AiFeature.SEMANTIC_SEARCH);
        assertThat(request.tone()).isEqualTo(AiTone.CONCISE);
        assertThat(request.length()).isEqualTo(AiLength.SHORT);
        assertThat(request.input()).contains("x".repeat(IntentPromptBuilder.MAX_QUERY_CHARS));
        assertThat(request.input()).doesNotContain("x".repeat(IntentPromptBuilder.MAX_QUERY_CHARS + 1));
        assertThat(request.context()).contains("electrical", "plumbing");
        assertThat(request.context()).doesNotContain(longQuery);
    }

    @Test
    void redactsEmailAndPhoneFromQueryAndNeverReceivesLocation() {
        AiGenerationRequest request = builder.build(
                "plumber jane.doe@example.com 0771234567", List.of());

        assertThat(request.input()).doesNotContain("jane.doe@example.com", "0771234567");
        assertThat(request.input()).contains("[email]", "[number]");
        assertThat(request.context()).doesNotContain("jane.doe@example.com", "0771234567");
    }
}
