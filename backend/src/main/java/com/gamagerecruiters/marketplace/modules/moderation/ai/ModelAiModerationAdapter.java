package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * AI-004 adapter that scores content with the external model service ({@code POST {model-service.url}/score}) and
 * returns its combined (model + regex) result behind {@link AiModerationPort}. Advisory only — like every AI-004 path
 * it never removes or hides content; a human moderator decides (BR-016).
 *
 * <p>Selected by {@code app.ai.moderation.model.enabled} (default false). When the flag is off this bean is not created
 * and the scorer uses {@link RuleBasedAiModerationAdapter} directly; when on, this bean is {@link Primary} and wraps the
 * rule-based adapter as its fallback.</p>
 *
 * <p>Fails safe end to end (SEC-024, SRS 12.6 resilience):</p>
 * <ul>
 *   <li>The text handed in is already PII-redacted by {@link PiiRedactor} upstream in {@link AiModerationScorer}; if
 *       redaction throws there, the port is never called, so no unredacted text can reach this adapter.</li>
 *   <li>Any failure — timeout, connection refused, 5xx, malformed/empty body, or a response failing validation — maps
 *       to a rule-based fallback ({@code fallbackUsed=true}); the adapter never throws.</li>
 *   <li>A lightweight circuit breaker opens after {@value #DEFAULT_FAILURE_THRESHOLD} consecutive failures and stays
 *       open for {@value #DEFAULT_OPEN_MILLIS} ms, then allows a single half-open trial, so a down service is not hit
 *       on every call.</li>
 *   <li>Connect and read timeouts are capped at {@value #MAX_TIMEOUT_MILLIS} ms.</li>
 *   <li>Logs carry only {@code cause={exceptionClass}} / status, never request text or PII.</li>
 * </ul>
 */
@Component
@Primary
@ConditionalOnProperty(name = "app.ai.moderation.model.enabled", havingValue = "true")
public class ModelAiModerationAdapter implements AiModerationPort {

    static final int DEFAULT_FAILURE_THRESHOLD = 5;
    static final long DEFAULT_OPEN_MILLIS = 30_000L;
    static final long MAX_TIMEOUT_MILLIS = 2_000L;

    private static final Logger log = LoggerFactory.getLogger(ModelAiModerationAdapter.class);
    private static final String DEFAULT_URL = "http://localhost:8000";

    private final RuleBasedAiModerationAdapter ruleBased;
    private final RestClient client;
    private final String scoreUrl;
    private final int failureThreshold;
    private final long openMillis;
    private final Clock clock;

    private final CircuitBreaker breaker;

    @Autowired
    public ModelAiModerationAdapter(
            RuleBasedAiModerationAdapter ruleBased,
            RestClient.Builder builder,
            @Value("${app.ai.moderation.model-service.url:" + DEFAULT_URL + "}") String modelServiceUrl) {
        this(ruleBased, buildClient(builder, MAX_TIMEOUT_MILLIS), modelServiceUrl,
                DEFAULT_FAILURE_THRESHOLD, DEFAULT_OPEN_MILLIS, Clock.systemUTC());
    }

    /** Test seam: inject a pre-built {@link RestClient} (pointed at a stub), breaker settings and a controllable clock. */
    ModelAiModerationAdapter(RuleBasedAiModerationAdapter ruleBased, RestClient client, String modelServiceUrl,
                             int failureThreshold, long openMillis, Clock clock) {
        this.ruleBased = ruleBased;
        this.client = client;
        this.scoreUrl = normalizeBaseUrl(modelServiceUrl) + "/score";
        this.failureThreshold = failureThreshold;
        this.openMillis = openMillis;
        this.clock = clock;
        this.breaker = new CircuitBreaker();
    }

    private static RestClient buildClient(RestClient.Builder builder, long timeoutMillis) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMillis))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMillis));
        return builder.requestFactory(factory).build();
    }

    @Override
    public ModerationScore scoreContent(String redactedText, ContentType contentType) {
        if (!breaker.allowRequest()) {
            log.warn("event=AI_MODEL_CIRCUIT_OPEN feature={} contentType={}", AiModerationScorer.FEATURE_ID,
                    contentType);
            return fallback(redactedText, contentType);
        }

        try {
            ScoreResponse response = call(redactedText, contentType);
            ModerationScore mapped = validateAndMap(response);
            if (mapped == null) {
                // Malformed / out-of-range response is a failure for the breaker, then a rule-based fallback.
                breaker.recordFailure();
                log.warn("event=AI_MODEL_INVALID_RESPONSE feature={} contentType={}", AiModerationScorer.FEATURE_ID,
                        contentType);
                return fallback(redactedText, contentType);
            }
            breaker.recordSuccess();
            return mapped;
        } catch (RuntimeException ex) {
            breaker.recordFailure();
            log.warn("event=AI_MODEL_CALL_FAILED feature={} contentType={} cause={}", AiModerationScorer.FEATURE_ID,
                    contentType, ex.getClass().getSimpleName());
            return fallback(redactedText, contentType);
        }
    }

    private ScoreResponse call(String redactedText, ContentType contentType) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", redactedText == null ? "" : redactedText);
        body.put("contentType", contentType == null ? null : contentType.name());
        return client.post()
                .uri(scoreUrl)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(ScoreResponse.class);
    }

    /**
     * Validates the response against the AI-004 contract: {@code score} present, finite and within [0, 1], and a
     * non-blank {@code category}. Returns a model-path {@link ModerationScore} when valid, otherwise null (the caller
     * then falls back). An empty body deserialises to null and is rejected here.
     */
    private ModerationScore validateAndMap(ScoreResponse response) {
        if (response == null || response.score() == null) {
            return null;
        }
        double score = response.score();
        if (!Double.isFinite(score) || score < 0.0 || score > 1.0) {
            return null;
        }
        String category = response.category();
        if (category == null || category.isBlank()) {
            return null;
        }
        List<String> hits = response.regexHits();
        return ModerationScore.fromModel(score, category, !hits.isEmpty(), hits, response.model());
    }

    private ModerationScore fallback(String redactedText, ContentType contentType) {
        return ModerationScore.ruleBasedFallback(ruleBased.scoreContent(redactedText, contentType));
    }

    private static String normalizeBaseUrl(String url) {
        String normalized = url == null || url.isBlank() ? DEFAULT_URL : url.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /** Current breaker state, for tests / diagnostics. */
    enum State { CLOSED, OPEN, HALF_OPEN }

    /**
     * Minimal thread-safe circuit breaker: {@code failureThreshold} consecutive failures open it for {@code openMillis};
     * once that window passes a single half-open trial is allowed, whose success closes the breaker and whose failure
     * re-opens it.
     */
    private final class CircuitBreaker {
        private volatile int consecutiveFailures;
        private final AtomicLong openedAt = new AtomicLong(-1L);
        private volatile boolean trialInFlight;

        synchronized boolean allowRequest() {
            if (openedAt.get() < 0) {
                return true; // CLOSED
            }
            long elapsed = clock.millis() - openedAt.get();
            if (elapsed < openMillis) {
                return false; // OPEN
            }
            // Window elapsed -> allow exactly one half-open trial.
            if (trialInFlight) {
                return false;
            }
            trialInFlight = true;
            return true;
        }

        synchronized void recordSuccess() {
            consecutiveFailures = 0;
            openedAt.set(-1L);
            trialInFlight = false;
        }

        synchronized void recordFailure() {
            trialInFlight = false;
            consecutiveFailures++;
            if (consecutiveFailures >= failureThreshold) {
                openedAt.set(clock.millis());
            }
        }

        State state() {
            if (openedAt.get() < 0) {
                return State.CLOSED;
            }
            return (clock.millis() - openedAt.get()) < openMillis ? State.OPEN : State.HALF_OPEN;
        }
    }

    /** Current circuit-breaker state (test / diagnostic helper). */
    State circuitState() {
        return breaker.state();
    }

    String scoreUrl() {
        return scoreUrl;
    }
}
