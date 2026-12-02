package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

class ModelAiModerationAdapterTest {

    private MockRestServiceServer server;
    private ModelAiModerationAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8000");
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new ModelAiModerationAdapter(
                builder.build(),
                new PiiRedactor(),
                new RuleBasedAiModerationAdapter(),
                ModelAiModerationAdapter.DEFAULT_MODEL_VERSION
        );
    }

    @Test
    void scoreContent_callsFastApiService_andReturnsModelScore() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"text":"You are an idiot","contentType":"MESSAGE"}
                        """))
                .andRespond(withSuccess("""
                        {"score":0.82,"riskLevel":"HIGH","category":"ABUSE","signals":["ABUSE_MODEL"],"modelVersion":"distilbert-v2"}
                        """, MediaType.APPLICATION_JSON));

        ModerationScore score = adapter.scoreContent("You are an idiot", ContentType.MESSAGE);

        server.verify();
        assertThat(score.score()).isEqualTo(0.82);
        assertThat(score.category()).isEqualTo("ABUSE");
        assertThat(score.matchedPatterns()).containsExactly("ABUSE_MODEL");
        assertThat(score.fallbackUsed()).isFalse();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_MODEL);
        assertThat(score.modelVersion()).isEqualTo("distilbert-v2");
    }

    @Test
    void scoreContent_masksPiiBeforeHttpCall() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).doesNotContain("0771234567");
                    assertThat(body).doesNotContain("alice@example.com");
                    assertThat(body).contains("[phone]");
                    assertThat(body).contains("[email]");
                })
                .andRespond(withSuccess("""
                        {"score":0.90,"riskLevel":"HIGH","category":"CONTACT_SHARING","signals":["PHONE","EMAIL"]}
                        """, MediaType.APPLICATION_JSON));

        ModerationScore score = adapter.scoreContent(
                "Call me at 0771234567 or alice@example.com", ContentType.MESSAGE);

        server.verify();
        assertThat(score.fallbackUsed()).isFalse();
        assertThat(score.category()).isEqualTo("CONTACT_SHARING");
    }

    @Test
    void scoreContent_fallsBackToRuleBased_on5xx() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andRespond(withServerError());

        ModerationScore score = adapter.scoreContent("You are an idiot", ContentType.MESSAGE);

        server.verify();
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_ABUSE);
    }

    @Test
    void scoreContent_fallsBackToRuleBased_onTimeout() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        ModerationScore score = adapter.scoreContent("Call me at [phone]", ContentType.MESSAGE);

        server.verify();
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
    }

    @Test
    void scoreContent_fallsBackToRuleBased_onConnectionRefused() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection refused", new ConnectException("Connection refused"));
                });

        ModerationScore score = adapter.scoreContent("Hello world", ContentType.REVIEW);

        server.verify();
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CLEAN);
    }

    @Test
    void scorer_logsPathLatencyFallbackAndModelVersion_toAiInteractionLogs() {
        server.expect(requestTo("http://localhost:8000/score"))
                .andRespond(withSuccess("""
                        {"score":0.88,"riskLevel":"HIGH","category":"FRAUD","signals":["FRAUD_MODEL"],"modelVersion":"distilbert-v2"}
                        """, MediaType.APPLICATION_JSON));

        AiInteractionLogRepository logRepository = mock(AiInteractionLogRepository.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-02T07:00:00Z"), ZoneOffset.UTC);
        AiModerationScorer scorer = new AiModerationScorer(
                adapter, new PiiRedactor(), logRepository, null, true, 0.60, 0.85, fixedClock);

        AiAssessment assessment = scorer.score("Send money first via gift card", ContentType.MESSAGE);

        assertThat(assessment.scored()).isTrue();
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        AiInteractionLog logged = captor.getValue();
        assertThat(logged.getPath()).isEqualTo(ModelAiModerationAdapter.PATH_MODEL);
        assertThat(logged.getModelVersion()).isEqualTo("distilbert-v2");
        assertThat(logged.isFallbackUsed()).isFalse();
        assertThat(logged.getLatencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(logged.getOutcome()).isEqualTo(AiInteractionLog.Outcome.SUCCESS);
    }

    @Test
    void wiring_selectsRuleBasedWhenFlagOff_andModelWhenFlagOn() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(PiiRedactor.class)
                .withUserConfiguration(RuleBasedAiModerationAdapter.class, ModelAiModerationAdapter.class);

        runner.withPropertyValues("app.ai.moderation.model.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(AiModerationPort.class);
                    assertThat(context.getBean(AiModerationPort.class)).isInstanceOf(RuleBasedAiModerationAdapter.class);
                });

        runner.withPropertyValues("app.ai.moderation.model.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(AiModerationPort.class);
                    assertThat(context.getBean(AiModerationPort.class)).isInstanceOf(ModelAiModerationAdapter.class);
                });
    }
}
