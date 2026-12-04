package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

/**
 * Verifies the AI-004 adapter is selected by {@code app.ai.moderation.model.enabled}: off (default) uses the rule-based
 * adapter and the model adapter is never created (no external call possible); on makes the model adapter the primary
 * {@link AiModerationPort}.
 */
class ModelAdapterSelectionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void flagOffUsesRuleBasedAdapterAndDoesNotCreateModelAdapter() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(ModelAiModerationAdapter.class);
            assertThat(context.getBean(AiModerationPort.class)).isInstanceOf(RuleBasedAiModerationAdapter.class);
        });
    }

    @Test
    void flagOnMakesModelAdapterThePrimaryPort() {
        runner.withPropertyValues("app.ai.moderation.model.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(ModelAiModerationAdapter.class);
            assertThat(context.getBean(AiModerationPort.class)).isInstanceOf(ModelAiModerationAdapter.class);
        });
    }

    @Configuration
    @Import({RuleBasedAiModerationAdapter.class, ModelAiModerationAdapter.class})
    static class TestConfig {
        @Bean
        @ConditionalOnMissingBean
        RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }
    }
}
