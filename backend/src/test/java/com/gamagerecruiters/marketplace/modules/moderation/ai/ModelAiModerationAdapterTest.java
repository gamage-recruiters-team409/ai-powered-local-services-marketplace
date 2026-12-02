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
                        {"score":0.82,"riskLevel":"HIGH_RISK","category":"ABUSE","signals":{"modelScore":0.82,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                        """, MediaType.APPLICATION_JSON));

        ModerationScore score = adapter.scoreContent("You are an idiot", ContentType.MESSAGE);

        server.verify();
        assertThat(score.score()).isEqualTo(0.82);
        assertThat(score.category()).isEqualTo("ABUSE");
        assertThat(score.regexMatched()).isFalse();
        assertThat(score.matchedPatterns()).isEmpty();
        assertThat(score.fallbackUsed()).isFalse();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_MODEL);
        assertThat(score.modelVersion()).isEqualTo("cnn-v1+regex");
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
                        {"score":0.95,"riskLevel":"HIGH_RISK","category":"off_platform","signals":{"modelScore":0.29,"regexScore":0.95,"regexHits":["phone","off_platform"]},"model":"cnn-v1+regex"}
                        """, MediaType.APPLICATION_JSON));

        ModerationScore score = adapter.scoreContent(
                "Call me at 0771234567 or alice@example.com", ContentType.MESSAGE);

        server.verify();
        assertThat(score.fallbackUsed()).isFalse();
        assertThat(score.category()).isEqualTo("off_platform");
        assertThat(score.regexMatched()).isTrue();
        assertThat(score.matchedPatterns()).containsExactly("phone", "off_platform");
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
                        {"score":0.88,"riskLevel":"HIGH_RISK","category":"FRAUD","signals":{"modelScore":0.88,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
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
        assertThat(logged.getModelVersion()).isEqualTo("cnn-v1+regex");
        assertThat(logged.isFallbackUsed()).isFalse();
        assertThat(logged.getLatencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(logged.getOutcome()).isEqualTo(AiInteractionLog.Outcome.SUCCESS);
    }

    @Test
    void scoreContent_failsClosedToLocalFallback_whenRedactionThrows() {
        PiiRedactor failingRedactor = mock(PiiRedactor.class);
        org.mockito.Mockito.when(failingRedactor.redact(any()))
                .thenThrow(new IllegalStateException("redactor unavailable"));

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8000");
        MockRestServiceServer noCallServer = MockRestServiceServer.bindTo(builder).build();
        ModelAiModerationAdapter failClosedAdapter = new ModelAiModerationAdapter(
                builder.build(),
                failingRedactor,
                new RuleBasedAiModerationAdapter(),
                ModelAiModerationAdapter.DEFAULT_MODEL_VERSION
        );

        ModerationScore score = failClosedAdapter.scoreContent(
                "You are an idiot, call 0771234567", ContentType.MESSAGE);

        noCallServer.verify();
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
        assertThat(score.modelVersion()).isNull();
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_ABUSE);
    }

    @Test
    void scoreContent_fallsBackToRuleBased_onIncompleteOrInvalidResponses() {
        String[] invalidPayloads = {
                """
                {"category":"CLEAN","signals":{"modelScore":0.1,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                """,
                """
                {"score":null,"category":"CLEAN","signals":{"modelScore":0.1,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                """,
                """
                {"score":1.5,"category":"ABUSE","signals":{"modelScore":1.5,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                """,
                """
                {"score":-0.1,"category":"ABUSE","signals":{"modelScore":0.1,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                """,
                "{not-valid-json",
                ""
        };

        for (String payload : invalidPayloads) {
            server.reset();
            server.expect(requestTo("http://localhost:8000/score"))
                    .andRespond(withSuccess(payload, MediaType.APPLICATION_JSON));

            ModerationScore score = adapter.scoreContent("You are an idiot", ContentType.MESSAGE);

            server.verify();
            assertThat(score.fallbackUsed()).isTrue();
            assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
            assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_ABUSE);
        }
    }

    @Test
    void scoreContent_fallsBackToRuleBased_onRealTransportReadTimeout() throws Exception {
        // Real transport timeout (not a mocked exception): a live HTTP server that holds the /score response far longer
        // than the configured read timeout. The adapter must give up on the read timeout and fall back locally, so the
        // call returns in well under the server's hold time — proving it did not wait for the (never-arriving) response.
        int serverHoldMs = 3000;
        int readTimeoutMs = 150;
        com.sun.net.httpserver.HttpServer slowServer =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(0), 0);
        slowServer.createContext("/score", exchange -> {
            try {
                Thread.sleep(serverHoldMs);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"score\":0.1,\"riskLevel\":\"SAFE\",\"category\":\"CLEAN\",\"signals\":{\"modelScore\":0.1,\"regexScore\":0.0,\"regexHits\":[]},\"model\":\"cnn-v1+regex\"}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        slowServer.start();
        try {
            String url = "http://localhost:" + slowServer.getAddress().getPort();
            ModelAiModerationAdapter timeoutAdapter = new ModelAiModerationAdapter(
                    new PiiRedactor(), url, 500, readTimeoutMs,
                    ModelAiModerationAdapter.DEFAULT_MODEL_VERSION,
                    RuleBasedAiModerationAdapter.DEFAULT_REGEX_BASE_SCORE
            );

            long startNanos = System.nanoTime();
            ModerationScore score = timeoutAdapter.scoreContent("You are an idiot", ContentType.MESSAGE);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

            assertThat(score.fallbackUsed()).isTrue();
            assertThat(score.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
            assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_ABUSE);
            // Fell back on the read timeout, nowhere near the server's 3s hold (generous upper bound for slow CI).
            assertThat(elapsedMs).isLessThan(serverHoldMs - 500L);
        } finally {
            slowServer.stop(0);
        }
    }

    @Test
    void circuitBreaker_tripsAfterRepeatedFailures_thenRecoversAfterCooldown() {
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(0L);
        int failureThreshold = 3;
        long cooldownMs = 1000L;

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8000");
        MockRestServiceServer breakerServer = MockRestServiceServer.bindTo(builder).build();
        ModelAiModerationAdapter breakerAdapter = new ModelAiModerationAdapter(
                builder.build(),
                new PiiRedactor(),
                new RuleBasedAiModerationAdapter(),
                ModelAiModerationAdapter.DEFAULT_MODEL_VERSION,
                failureThreshold,
                cooldownMs,
                now::get
        );

        // Exactly 3 outbound calls are expected to reach the (failing) service before the breaker opens, then exactly
        // one more trial call after the cooldown. If the open breaker let a call through, MockRestServiceServer would
        // see an unexpected 4th request during the open window and fail.
        for (int i = 0; i < failureThreshold; i++) {
            breakerServer.expect(requestTo("http://localhost:8000/score")).andRespond(withServerError());
        }
        breakerServer.expect(requestTo("http://localhost:8000/score"))
                .andRespond(withSuccess("""
                        {"score":0.81,"riskLevel":"HIGH_RISK","category":"ABUSE","signals":{"modelScore":0.81,"regexScore":0.0,"regexHits":[]},"model":"cnn-v1+regex"}
                        """, MediaType.APPLICATION_JSON));

        // 3 real failures trip the breaker; each still falls back.
        for (int i = 0; i < failureThreshold; i++) {
            ModerationScore failing = breakerAdapter.scoreContent("You are an idiot", ContentType.MESSAGE);
            assertThat(failing.fallbackUsed()).isTrue();
            assertThat(failing.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);
        }

        // Breaker now OPEN: this call short-circuits to fallback WITHOUT any outbound HTTP (no server expectation used).
        ModerationScore shortCircuited = breakerAdapter.scoreContent("You are an idiot", ContentType.MESSAGE);
        assertThat(shortCircuited.fallbackUsed()).isTrue();
        assertThat(shortCircuited.path()).isEqualTo(ModelAiModerationAdapter.PATH_FALLBACK);

        // Advance past the cooldown → a half-open trial is allowed → the (now healthy) service responds and closes it.
        now.addAndGet(cooldownMs + 1L);
        ModerationScore recovered = breakerAdapter.scoreContent("You are an idiot", ContentType.MESSAGE);
        assertThat(recovered.fallbackUsed()).isFalse();
        assertThat(recovered.path()).isEqualTo(ModelAiModerationAdapter.PATH_MODEL);
        assertThat(recovered.score()).isEqualTo(0.81);

        breakerServer.verify();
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
