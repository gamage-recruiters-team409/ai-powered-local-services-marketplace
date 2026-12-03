package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.sun.net.httpserver.HttpServer;

/**
 * AI-004 model adapter tests against a real local HTTP stub, using the documented FastAPI response shape. Covers
 * success (model path), service down / timeout, every invalid-response shape, and the circuit breaker — each proving
 * the adapter never throws and falls back to the rule-based adapter.
 */
class ModelAiModerationAdapterTest {

    private static final String VALID_BODY = """
            { "score":0.95, "riskLevel":"HIGH_RISK", "category":"off_platform",
              "signals":{ "modelScore":0.29, "regexScore":0.95, "regexHits":["phone","off_platform"] },
              "model":"cnn-v1+regex" }""";

    private final RuleBasedAiModerationAdapter ruleBased = new RuleBasedAiModerationAdapter();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    // --- success -------------------------------------------------------------------------------------------------

    @Test
    void successReturnsModelPathWithModelIdAndCombinedScore() {
        AtomicInteger hits = startStub(200, "application/json", VALID_BODY, 0);
        ModelAiModerationAdapter adapter = adapter(client(2000), MutableClock.start());

        ModerationScore score = adapter.scoreContent("call me on [phone]", ContentType.MESSAGE);

        assertThat(score.path()).isEqualTo(ModerationScore.PATH_MODEL);
        assertThat(score.fallbackUsed()).isFalse();
        assertThat(score.modelVersion()).isEqualTo("cnn-v1+regex");
        assertThat(score.score()).isEqualTo(0.95);
        assertThat(score.category()).isEqualTo("off_platform");
        assertThat(score.regexMatched()).isTrue();
        assertThat(score.matchedPatterns()).containsExactly("phone", "off_platform");
        assertThat(hits.get()).isEqualTo(1);
    }

    // --- service down / timeout ---------------------------------------------------------------------------------

    @Test
    void connectionRefusedFallsBackToRuleBased() {
        // Point at a port with nothing listening.
        ModelAiModerationAdapter adapter = new ModelAiModerationAdapter(
                ruleBased, client(500), "http://localhost:59997",
                ModelAiModerationAdapter.DEFAULT_FAILURE_THRESHOLD, ModelAiModerationAdapter.DEFAULT_OPEN_MILLIS,
                MutableClock.start());

        ModerationScore score = adapter.scoreContent("call me on [phone]", ContentType.MESSAGE);

        assertThat(score.path()).isEqualTo(ModerationScore.PATH_RULE_BASED);
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.modelVersion()).isNull();
    }

    @Test
    void readTimeoutFallsBackToRuleBased() {
        startStub(200, "application/json", VALID_BODY, 1500); // delay beyond the 300ms read timeout
        ModelAiModerationAdapter adapter = adapter(client(300), MutableClock.start());

        ModerationScore score = adapter.scoreContent("hello", ContentType.MESSAGE);

        assertThat(score.path()).isEqualTo(ModerationScore.PATH_RULE_BASED);
        assertThat(score.fallbackUsed()).isTrue();
    }

    @Test
    void serverErrorFallsBackToRuleBased() {
        startStub(500, "application/json", "{\"error\":\"boom\"}", 0);
        ModelAiModerationAdapter adapter = adapter(client(2000), MutableClock.start());

        ModerationScore score = adapter.scoreContent("hello", ContentType.MESSAGE);

        assertThat(score.path()).isEqualTo(ModerationScore.PATH_RULE_BASED);
        assertThat(score.fallbackUsed()).isTrue();
    }

    // --- invalid responses --------------------------------------------------------------------------------------

    @Test
    void missingScoreFallsBackAndIsNotAModelAssessment() {
        startStub(200, "application/json",
                "{\"riskLevel\":\"HIGH_RISK\",\"category\":\"off_platform\",\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void nullScoreFallsBack() {
        startStub(200, "application/json",
                "{\"score\":null,\"category\":\"off_platform\",\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void outOfRangeScoreFallsBack() {
        startStub(200, "application/json",
                "{\"score\":1.7,\"category\":\"off_platform\",\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void blankCategoryFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.9,\"category\":\"  \",\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void malformedJsonFallsBack() {
        startStub(200, "application/json", "{not json", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void emptyBodyFallsBack() {
        startStub(200, "application/json", "", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    // --- circuit breaker ----------------------------------------------------------------------------------------

    @Test
    void breakerOpensAfterConsecutiveFailuresThenHalfOpensAfterWindow() {
        AtomicInteger hits = startStub(500, "application/json", "{\"error\":\"down\"}", 0);
        MutableClock clock = MutableClock.start();
        ModelAiModerationAdapter adapter = new ModelAiModerationAdapter(
                ruleBased, client(2000), baseUrl(), 3, 30_000L, clock);

        // 3 consecutive failures -> breaker opens. Each of these hit the stub.
        for (int i = 0; i < 3; i++) {
            assertFallback(adapter.scoreContent("x", ContentType.MESSAGE));
        }
        assertThat(adapter.circuitState()).isEqualTo(ModelAiModerationAdapter.State.OPEN);
        int hitsAfterOpen = hits.get();

        // While open, calls short-circuit to fallback without touching the stub.
        assertFallback(adapter.scoreContent("x", ContentType.MESSAGE));
        assertThat(hits.get()).isEqualTo(hitsAfterOpen);

        // After the open window a single half-open trial is allowed (one more stub hit).
        clock.advance(Duration.ofMillis(30_001L));
        assertFallback(adapter.scoreContent("x", ContentType.MESSAGE));
        assertThat(hits.get()).isEqualTo(hitsAfterOpen + 1);
    }

    @Test
    void breakerClosesAfterHalfOpenTrialSucceeds() {
        AtomicReference<Boolean> healthy = new AtomicReference<>(Boolean.FALSE);
        MutableClock clock = MutableClock.start();
        startSwitchableStub(healthy);
        ModelAiModerationAdapter adapter = new ModelAiModerationAdapter(
                ruleBased, client(2000), baseUrl(), 3, 30_000L, clock);

        for (int i = 0; i < 3; i++) {
            adapter.scoreContent("x", ContentType.MESSAGE);
        }
        assertThat(adapter.circuitState()).isEqualTo(ModelAiModerationAdapter.State.OPEN);

        healthy.set(Boolean.TRUE);
        clock.advance(Duration.ofMillis(30_001L));
        ModerationScore score = adapter.scoreContent("x", ContentType.MESSAGE);

        assertThat(score.path()).isEqualTo(ModerationScore.PATH_MODEL);
        assertThat(adapter.circuitState()).isEqualTo(ModelAiModerationAdapter.State.CLOSED);
    }

    // --- helpers ------------------------------------------------------------------------------------------------

    private void assertFallback(ModerationScore score) {
        assertThat(score.path()).isEqualTo(ModerationScore.PATH_RULE_BASED);
        assertThat(score.fallbackUsed()).isTrue();
        assertThat(score.modelVersion()).isNull();
    }

    private ModelAiModerationAdapter adapter(RestClient client, MutableClock clock) {
        return new ModelAiModerationAdapter(ruleBased, client, baseUrl(),
                ModelAiModerationAdapter.DEFAULT_FAILURE_THRESHOLD, ModelAiModerationAdapter.DEFAULT_OPEN_MILLIS, clock);
    }

    private String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private RestClient client(long timeoutMillis) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMillis))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMillis));
        return RestClient.builder().requestFactory(factory).build();
    }

    private AtomicInteger startStub(int status, String contentType, String body, long delayMillis) {
        AtomicInteger hits = new AtomicInteger();
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/score", exchange -> {
            hits.incrementAndGet();
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                if (bytes.length > 0) {
                    os.write(bytes);
                }
            }
        });
        server.start();
        return hits;
    }

    private void startSwitchableStub(AtomicReference<Boolean> healthy) {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/score", exchange -> {
            boolean ok = Boolean.TRUE.equals(healthy.get());
            byte[] bytes = (ok ? VALID_BODY : "{\"error\":\"down\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(ok ? 200 : 500, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
    }
}
