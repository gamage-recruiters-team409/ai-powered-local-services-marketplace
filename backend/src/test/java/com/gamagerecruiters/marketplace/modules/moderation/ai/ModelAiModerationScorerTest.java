package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.sun.net.httpserver.HttpServer;

/**
 * End-to-end AI-004 tests through {@link AiModerationScorer} with the real {@link PiiRedactor}, the real
 * {@link ModelAiModerationAdapter} and a live HTTP stub standing in for the FastAPI service. Besides the
 * success/fail-closed logging, these cover F1 (PR #101): a redacted contact message must (a) leave NO original
 * contact value on the wire — only redaction tokens — and (b) keep its contact-sharing risk signal.
 */
class ModelAiModerationScorerTest {

    private static final String VALID_BODY = """
            { "score":0.95, "riskLevel":"HIGH_RISK", "category":"OFF_PLATFORM",
              "signals":{ "modelScore":0.29, "regexScore":0.95, "regexHits":["phone","off_platform"] },
              "model":"cnn-v1+regex" }""";

    // Off-platform phrases the stub (mimicking the fixed service) recognises; phones/emails arrive as tokens.
    private static final Pattern OFF_PLATFORM = Pattern.compile(
            "(?i)(outside the platform|off platform|pay cash|cash outside|call me|my number|contact me directly)");

    private final AiInteractionLogRepository logRepository = mock(AiInteractionLogRepository.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>();

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private AiModerationScorer scorer() {
        ModelAiModerationAdapter port = new ModelAiModerationAdapter(new RuleBasedAiModerationAdapter(), client(),
                baseUrl(), ModelAiModerationAdapter.DEFAULT_FAILURE_THRESHOLD,
                ModelAiModerationAdapter.DEFAULT_OPEN_MILLIS, Clock.systemUTC());
        return new AiModerationScorer(port, new PiiRedactor(), logRepository, settings, true, 0.60, 0.85, clock);
    }

    @Test
    void modelSuccessIsLoggedAsModelPathWithModelIdAndNoFallback() {
        startStub();

        AiAssessment assessment = scorer().score("please call me on 0771234567", ContentType.MESSAGE);

        assertThat(assessment.scored()).isTrue();
        assertThat(assessment.score()).isEqualTo(0.95);
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        AiInteractionLog logged = captor.getValue();
        assertThat(logged.getOutcome()).isEqualTo(AiInteractionLog.Outcome.SUCCESS);
        assertThat(logged.getPath()).isEqualTo(ModerationScore.PATH_MODEL);
        assertThat(logged.getModelVersion()).isEqualTo("cnn-v1+regex");
        assertThat(logged.isFallbackUsed()).isFalse();
    }

    @Test
    void failingRedactorMakesZeroOutboundHttpCallsAndLogsNoRawText() {
        AtomicInteger hits = startStub();
        ModelAiModerationAdapter port = new ModelAiModerationAdapter(new RuleBasedAiModerationAdapter(), client(),
                baseUrl(), ModelAiModerationAdapter.DEFAULT_FAILURE_THRESHOLD,
                ModelAiModerationAdapter.DEFAULT_OPEN_MILLIS, Clock.systemUTC());
        PiiRedactor failing = mock(PiiRedactor.class);
        String raw = "secret 0771234567";
        when(failing.redact(raw)).thenThrow(new RuntimeException("redactor boom"));
        AiModerationScorer scorer = new AiModerationScorer(port, failing, logRepository, settings,
                true, 0.60, 0.85, clock);

        AiAssessment assessment = scorer.score(raw, ContentType.MESSAGE);

        assertThat(assessment.scored()).isFalse();
        assertThat(hits.get()).isZero();
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        AiInteractionLog logged = captor.getValue();
        assertThat(logged.getOutcome()).isEqualTo(AiInteractionLog.Outcome.ERROR);
        assertThat(logged.getInputHash()).isEqualTo("REDACTION_UNAVAILABLE");
        assertThat(logged.isFallbackUsed()).isTrue();
    }

    // --- F1: contact signal survives redaction, and no raw PII leaves the platform ------------------------------

    @Test
    void f1_phoneIsSentAsTokenAndKeepsContactRisk() {
        startServiceMimicStub();

        AiAssessment assessment = scorer().score("ring me on 077 123 4567 tonight", ContentType.MESSAGE);

        // (a) the outbound body carries the [phone] token, never the original number.
        assertThat(lastRequestBody.get()).contains("[phone]");
        assertThat(lastRequestBody.get()).doesNotContain("077 123 4567").doesNotContain("0771234567");
        // (b) the contact-sharing signal is preserved and scores high-risk.
        assertThat(assessment.scored()).isTrue();
        assertThat(assessment.score()).isGreaterThanOrEqualTo(0.85);
        assertThat(assessment.signals().regexMatched()).isTrue();
        assertThat(assessment.signals().intentLabel()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
    }

    @Test
    void f1_emailIsSentAsTokenAndKeepsContactRisk() {
        startServiceMimicStub();

        AiAssessment assessment = scorer().score("reach me at seller@example.com", ContentType.MESSAGE);

        assertThat(lastRequestBody.get()).contains("[email]");
        assertThat(lastRequestBody.get()).doesNotContain("seller@example.com");
        assertThat(assessment.score()).isGreaterThanOrEqualTo(0.85);
        assertThat(assessment.signals().matchedPatterns()).contains("email");
    }

    @Test
    void f1_messagingPlatformIsSentAsTokenAndKeepsContactRisk() {
        startServiceMimicStub();

        AiAssessment assessment = scorer().score("add me on whatsapp", ContentType.MESSAGE);

        assertThat(lastRequestBody.get()).contains("[app]");
        assertThat(lastRequestBody.get().toLowerCase()).doesNotContain("whatsapp");
        assertThat(assessment.score()).isGreaterThanOrEqualTo(0.85);
        assertThat(assessment.signals().matchedPatterns()).contains("off_platform");
    }

    @Test
    void f1_offPlatformPhraseKeepsContactRisk() {
        startServiceMimicStub();

        AiAssessment assessment = scorer().score("lets pay cash outside the platform", ContentType.MESSAGE);

        // Off-platform phrases are not PII, so they are not masked, but the contact signal must still be kept.
        assertThat(assessment.score()).isGreaterThanOrEqualTo(0.85);
        assertThat(assessment.signals().intentLabel()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
        assertThat(assessment.signals().matchedPatterns()).contains("off_platform");
    }

    @Test
    void f1_javaSideFloorsContactRiskEvenWhenServiceScoresLow() {
        // Stub mimics a service that did NOT apply the contact floor (low score, SAFE, no regex hits).
        startLowScoreStub();

        AiAssessment assessment = scorer().score("call me on 0771234567", ContentType.MESSAGE);

        // The trusted upstream redaction token ([phone]) still floors the risk on the Java side.
        assertThat(lastRequestBody.get()).contains("[phone]").doesNotContain("0771234567");
        assertThat(assessment.score()).isEqualTo(0.95);
        assertThat(assessment.signals().intentLabel()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
        assertThat(assessment.signals().regexMatched()).isTrue();
    }

    // --- stubs --------------------------------------------------------------------------------------------------

    private String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private RestClient client() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(2000)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(2000));
        return RestClient.builder().requestFactory(factory).build();
    }

    /** Fixed VALID_BODY stub (used by the logging tests). */
    private AtomicInteger startStub() {
        AtomicInteger hits = new AtomicInteger();
        createServer((reqBody, exchange) -> {
            hits.incrementAndGet();
            respond(exchange, 200, VALID_BODY);
        });
        return hits;
    }

    /** Stub that faithfully mimics the FIXED FastAPI /score: token-aware regex layer, score = max(model, regex). */
    private void startServiceMimicStub() {
        createServer((reqBody, exchange) -> {
            String text = mapper.readTree(reqBody).path("text").asText("");
            List<String> hits = new ArrayList<>();
            if (text.contains("[phone]")) {
                hits.add("phone");
            }
            if (text.contains("[email]")) {
                hits.add("email");
            }
            if (text.contains("[app]") || OFF_PLATFORM.matcher(text).find()) {
                hits.add("off_platform");
            }
            double modelScore = 0.05; // deliberately low so the regex layer is what carries the signal
            double regexScore = hits.isEmpty() ? 0.0 : 0.95;
            double finalScore = Math.max(modelScore, regexScore);
            String category = !hits.isEmpty() ? "OFF_PLATFORM" : (finalScore >= 0.60 ? "FLAG" : "SAFE");
            String level = finalScore >= 0.85 ? "HIGH_RISK" : (finalScore >= 0.60 ? "FLAG" : "SAFE");
            respond(exchange, 200, json(finalScore, level, category, modelScore, regexScore, hits));
        });
    }

    /** Stub mimicking a service that returned a low, SAFE score with no regex hits (to exercise the Java-side floor). */
    private void startLowScoreStub() {
        createServer((reqBody, exchange) ->
                respond(exchange, 200, json(0.10, "SAFE", "SAFE", 0.10, 0.0, List.of())));
    }

    private String json(double score, String level, String category, double modelScore, double regexScore,
                        List<String> hits) {
        try {
            Map<String, Object> signals = new LinkedHashMap<>();
            signals.put("modelScore", modelScore);
            signals.put("regexScore", regexScore);
            signals.put("regexHits", hits);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("score", score);
            body.put("riskLevel", level);
            body.put("category", category);
            body.put("signals", signals);
            body.put("model", "cnn-v1+regex");
            return mapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Handler {
        void handle(String requestBody, com.sun.net.httpserver.HttpExchange exchange) throws IOException;
    }

    private void createServer(Handler handler) {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/score", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastRequestBody.set(reqBody);
            handler.handle(reqBody, exchange);
        });
        server.start();
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
