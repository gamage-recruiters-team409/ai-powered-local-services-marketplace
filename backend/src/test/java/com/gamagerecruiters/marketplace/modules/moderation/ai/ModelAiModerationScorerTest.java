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
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.sun.net.httpserver.HttpServer;

/**
 * End-to-end AI-004 tests through {@link AiModerationScorer} with the real {@link ModelAiModerationAdapter} and a live
 * HTTP stub: a model success is logged as {@code path=model} with the model id and no fallback, and a failing redactor
 * makes zero outbound HTTP calls (SEC-024 fail-closed) without logging any text / PII.
 */
class ModelAiModerationScorerTest {

    private static final String VALID_BODY = """
            { "score":0.95, "riskLevel":"HIGH_RISK", "category":"off_platform",
              "signals":{ "modelScore":0.29, "regexScore":0.95, "regexHits":["phone","off_platform"] },
              "model":"cnn-v1+regex" }""";

    private final AiInteractionLogRepository logRepository = mock(AiInteractionLogRepository.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void modelSuccessIsLoggedAsModelPathWithModelIdAndNoFallback() {
        startStub();
        ModelAiModerationAdapter port = new ModelAiModerationAdapter(new RuleBasedAiModerationAdapter(), client(),
                baseUrl(), ModelAiModerationAdapter.DEFAULT_FAILURE_THRESHOLD,
                ModelAiModerationAdapter.DEFAULT_OPEN_MILLIS, Clock.systemUTC());
        AiModerationScorer scorer = new AiModerationScorer(port, new PiiRedactor(), logRepository, settings,
                true, 0.60, 0.85, clock);

        AiAssessment assessment = scorer.score("please call me on 0771234567", ContentType.MESSAGE);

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

    private String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private RestClient client() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(2000)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(2000));
        return RestClient.builder().requestFactory(factory).build();
    }

    private AtomicInteger startStub() {
        AtomicInteger hits = new AtomicInteger();
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/score", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = VALID_BODY.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return hits;
    }
}
