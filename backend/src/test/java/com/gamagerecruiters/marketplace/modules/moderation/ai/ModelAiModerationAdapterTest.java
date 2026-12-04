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
            { "score":0.95, "riskLevel":"HIGH_RISK", "category":"OFF_PLATFORM",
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
        // OFF_PLATFORM maps to the domain CONTACT_SHARING label (and the trusted contact floor confirms it).
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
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

    // --- F2: full contract validation (each invalid shape -> fallback, never a model assessment) ----------------

    @Test
    void unsupportedCategoryFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.1,\"riskLevel\":\"SAFE\",\"category\":\"UNKNOWN\","
                + "\"signals\":{\"modelScore\":0.1,\"regexScore\":0.0,\"regexHits\":[]},\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void unsupportedRiskLevelFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.5,\"riskLevel\":\"WEIRD\",\"category\":\"FLAG\","
                + "\"signals\":{\"modelScore\":0.5,\"regexScore\":0.0,\"regexHits\":[]},\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void incompleteResponseMissingSignalsFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.9,\"riskLevel\":\"HIGH_RISK\",\"category\":\"OFF_PLATFORM\",\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void invalidNestedSignalsFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.9,\"riskLevel\":\"HIGH_RISK\",\"category\":\"OFF_PLATFORM\","
                + "\"signals\":{\"modelScore\":1.5,\"regexScore\":0.0,\"regexHits\":[]},\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void unsupportedRegexHitFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.9,\"riskLevel\":\"HIGH_RISK\",\"category\":\"OFF_PLATFORM\","
                + "\"signals\":{\"modelScore\":0.9,\"regexScore\":0.95,\"regexHits\":[\"phone\",\"ssn\"]},"
                + "\"model\":\"cnn-v1+regex\"}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void missingModelIdFallsBack() {
        startStub(200, "application/json",
                "{\"score\":0.1,\"riskLevel\":\"SAFE\",\"category\":\"SAFE\","
                + "\"signals\":{\"modelScore\":0.1,\"regexScore\":0.0,\"regexHits\":[]},\"model\":null}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void arbitraryMetadataOnlyFallsBack() {
        startStub(200, "application/json", "{\"foo\":\"bar\",\"baz\":123,\"nested\":{\"a\":1}}", 0);
        assertFallback(adapter(client(2000), MutableClock.start()).scoreContent("x", ContentType.MESSAGE));
    }

    @Test
    void validResponseWithExtraMetadataStillSucceedsAsModel() {
        // Unknown fields are ignored; a contract-conforming response is still a valid model assessment.
        startStub(200, "application/json",
                "{\"score\":0.7,\"riskLevel\":\"FLAG\",\"category\":\"FLAG\","
                + "\"signals\":{\"modelScore\":0.7,\"regexScore\":0.0,\"regexHits\":[]},"
                + "\"model\":\"cnn-v1+regex\",\"debugInfo\":\"ignored\",\"extra\":{\"x\":1}}", 0);
        ModerationScore score = adapter(client(2000), MutableClock.start()).scoreContent("hello", ContentType.MESSAGE);
        assertThat(score.path()).isEqualTo(ModerationScore.PATH_MODEL);
        assertThat(score.category()).isEqualTo(ModelAiModerationAdapter.CATEGORY_FLAGGED);
        assertThat(score.score()).isEqualTo(0.7);
        assertThat(score.regexMatched()).isFalse();
    }

    @Test
    void safeCategoryMapsToCleanDomainLabel() {
        startStub(200, "application/json",
                "{\"score\":0.05,\"riskLevel\":\"SAFE\",\"category\":\"SAFE\","
                + "\"signals\":{\"modelScore\":0.05,\"regexScore\":0.0,\"regexHits\":[]},\"model\":\"cnn-v1+regex\"}", 0);
        ModerationScore score = adapter(client(2000), MutableClock.start()).scoreContent("hello", ContentType.MESSAGE);
        assertThat(score.path()).isEqualTo(ModerationScore.PATH_MODEL);
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CLEAN);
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

    // --- F3: generational breaker — stale completions cannot corrupt a newer transition -------------------------

    @Test
    void staleSuccessCannotBypassCooldown() {
        MutableClock clock = MutableClock.start();
        ModelAiModerationAdapter a = breakerAdapter(2, 30_000L, clock);

        ModelAiModerationAdapter.Admission slow = a.breakerAdmit();              // admitted while CLOSED (gen G)
        a.breakerRecordFailure(a.breakerAdmit().generation());                   // failure 1
        a.breakerRecordFailure(a.breakerAdmit().generation());                   // failure 2 -> breaker OPENs (gen G+1)
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.OPEN);
        assertThat(a.breakerAdmit().admitted()).isFalse();                       // OPEN -> new requests rejected

        a.breakerRecordSuccess(slow.generation());                              // stale success from the old generation
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.OPEN); // must NOT close before cooldown
    }

    @Test
    void staleFailureCannotInvalidateActiveRecoveryTrial() {
        MutableClock clock = MutableClock.start();
        ModelAiModerationAdapter a = breakerAdapter(1, 30_000L, clock);

        ModelAiModerationAdapter.Admission straggler = a.breakerAdmit();         // pre-open admission (gen G)
        a.breakerRecordFailure(a.breakerAdmit().generation());                   // -> OPEN (gen G+1)
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.OPEN);

        clock.advance(Duration.ofMillis(30_001L));
        ModelAiModerationAdapter.Admission trial = a.breakerAdmit();             // HALF_OPEN trial (gen G+2)
        assertThat(trial.admitted()).isTrue();
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.HALF_OPEN);

        a.breakerRecordFailure(straggler.generation());                         // stale failure -> ignored
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.HALF_OPEN); // trial still active

        a.breakerRecordSuccess(trial.generation());                             // only the trial recovers
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.CLOSED);
    }

    @Test
    void onlyAuthorizedHalfOpenTrialTransitionsToClosed() {
        MutableClock clock = MutableClock.start();
        ModelAiModerationAdapter a = breakerAdapter(1, 30_000L, clock);

        a.breakerRecordFailure(a.breakerAdmit().generation());                   // -> OPEN
        clock.advance(Duration.ofMillis(30_001L));
        ModelAiModerationAdapter.Admission trial = a.breakerAdmit();             // the one authorized trial
        assertThat(trial.admitted()).isTrue();
        assertThat(a.breakerAdmit().admitted()).isFalse();                       // only one trial admitted at a time

        a.breakerRecordSuccess(trial.generation() - 1);                         // stale success -> ignored
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.HALF_OPEN);

        a.breakerRecordSuccess(trial.generation());                             // the trial closes it
        assertThat(a.circuitState()).isEqualTo(ModelAiModerationAdapter.State.CLOSED);
    }

    // --- helpers ------------------------------------------------------------------------------------------------

    private ModelAiModerationAdapter breakerAdapter(int threshold, long openMillis, MutableClock clock) {
        // No HTTP is made in these tests — only the breaker seam is exercised — so the URL is never contacted.
        return new ModelAiModerationAdapter(ruleBased, client(2000), "http://localhost:1", threshold, openMillis, clock);
    }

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
