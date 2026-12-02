package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * Model-backed AI-004 adapter calling the FastAPI scoring service ({@code POST /score}).
 *
 * <p>Enabled when {@code app.ai.moderation.model.enabled=true}. Always masks PII before sending text over HTTP
 * (SEC-024) and falls back to {@link RuleBasedAiModerationAdapter} on any error or invalid response (SRS 12.6) so
 * scoring never blocks case creation.</p>
 */
@Component
@ConditionalOnProperty(name = "app.ai.moderation.model.enabled", havingValue = "true")
public class ModelAiModerationAdapter implements AiModerationPort {

    public static final String PATH_MODEL = "model";
    public static final String PATH_FALLBACK = "rule-based-fallback";
    public static final String DEFAULT_MODEL_VERSION = "fastapi-v1";

    /** Consecutive transport/outage failures that trip the breaker (SRS 12.6 — bounded protection for sustained outages). */
    static final int DEFAULT_FAILURE_THRESHOLD = 5;
    /** How long the breaker stays open (ms): every call short-circuits straight to the rule-based fallback meanwhile. */
    static final long DEFAULT_COOLDOWN_MS = 30_000L;

    private static final Logger log = LoggerFactory.getLogger(ModelAiModerationAdapter.class);

    private final RestClient restClient;
    private final PiiRedactor piiRedactor;
    private final RuleBasedAiModerationAdapter fallbackAdapter;
    private final String defaultModelVersion;
    private final CircuitBreaker breaker;

    @Autowired
    public ModelAiModerationAdapter(
            PiiRedactor piiRedactor,
            @Value("${app.ai.moderation.model-service.url:http://localhost:8000}") String serviceUrl,
            @Value("${app.ai.moderation.model-service.connect-timeout-ms:1000}") int connectTimeoutMs,
            @Value("${app.ai.moderation.model-service.read-timeout-ms:1000}") int readTimeoutMs,
            @Value("${app.ai.moderation.model-service.version:" + DEFAULT_MODEL_VERSION + "}") String defaultModelVersion,
            @Value("${app.ai.moderation.regex.base-score:" + RuleBasedAiModerationAdapter.DEFAULT_REGEX_BASE_SCORE + "}")
            double regexBaseScore) {
        this(buildRestClient(serviceUrl, connectTimeoutMs, readTimeoutMs),
                piiRedactor,
                new RuleBasedAiModerationAdapter(regexBaseScore),
                defaultModelVersion);
    }

    ModelAiModerationAdapter(RestClient restClient,
                             PiiRedactor piiRedactor,
                             RuleBasedAiModerationAdapter fallbackAdapter,
                             String defaultModelVersion) {
        this(restClient, piiRedactor, fallbackAdapter, defaultModelVersion,
                DEFAULT_FAILURE_THRESHOLD, DEFAULT_COOLDOWN_MS, System::currentTimeMillis);
    }

    ModelAiModerationAdapter(RestClient restClient,
                             PiiRedactor piiRedactor,
                             RuleBasedAiModerationAdapter fallbackAdapter,
                             String defaultModelVersion,
                             int failureThreshold,
                             long cooldownMillis,
                             java.util.function.LongSupplier clockMillis) {
        this.restClient = restClient;
        this.piiRedactor = piiRedactor;
        this.fallbackAdapter = fallbackAdapter;
        this.defaultModelVersion = defaultModelVersion;
        this.breaker = new CircuitBreaker(failureThreshold, cooldownMillis, clockMillis);
    }

    private static RestClient buildRestClient(String serviceUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)));
        factory.setReadTimeout(Duration.ofMillis(Math.max(100, readTimeoutMs)));
        return RestClient.builder()
                .baseUrl(serviceUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public ModerationScore scoreContent(String redactedText, ContentType contentType) {
        String input = redactedText == null ? "" : redactedText;
        String safeText;
        try {
            safeText = piiRedactor.redact(input).maskedText();
        } catch (RuntimeException ex) {
            // SEC-024: Fail closed — never send potentially unredacted text over HTTP; use local fallback.
            log.warn("event=AI_MODEL_REDACTION_FAILED contentType={} cause={}",
                    contentType, ex.getClass().getSimpleName());
            return fallback(input, contentType);
        }

        // Bounded protection for sustained outages: while the breaker is open after repeated transport failures,
        // short-circuit straight to the rule-based fallback for the cooldown window instead of hammering a service
        // that is already down (SRS 12.6). Connect/read timeouts still apply to every call that does go out.
        if (!breaker.allowRequest()) {
            log.debug("event=AI_MODEL_CIRCUIT_OPEN contentType={}", contentType);
            return fallback(safeText, contentType);
        }

        try {
            ScoreRequest request = new ScoreRequest(
                    safeText,
                    contentType == null ? ContentType.MESSAGE.name() : contentType.name()
            );

            ScoreResponse response = restClient.post()
                    .uri("/score")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(ScoreResponse.class);

            if (response == null || !isValidResponse(response)) {
                // The service responded but with unusable data — it is up, so this is NOT an outage signal: fall back
                // without counting it against the breaker.
                log.warn("event=AI_MODEL_INVALID_RESPONSE contentType={}", contentType);
                return fallback(safeText, contentType);
            }

            List<String> regexHits = (response.signals() != null && response.signals().regexHits() != null)
                    ? List.copyOf(response.signals().regexHits())
                    : List.of();
            boolean regexMatched = !regexHits.isEmpty();
            String version = (response.model() != null && !response.model().isBlank())
                    ? response.model()
                    : defaultModelVersion;

            breaker.recordSuccess();
            return new ModerationScore(
                    response.score(),
                    response.category(),
                    regexMatched,
                    regexHits,
                    false,
                    PATH_MODEL,
                    version
            );
        } catch (RuntimeException ex) {
            // A thrown exception (connection refused, read timeout, 5xx) is a genuine outage signal — count it.
            breaker.recordFailure();
            log.warn("event=AI_MODEL_CALL_FAILED contentType={} cause={}",
                    contentType, ex.getClass().getSimpleName());
            return fallback(safeText, contentType);
        }
    }

    private ModerationScore fallback(String safeText, ContentType contentType) {
        ModerationScore fb = fallbackAdapter.scoreContent(safeText, contentType);
        return new ModerationScore(
                fb.score(),
                fb.category(),
                fb.regexMatched(),
                fb.matchedPatterns(),
                true,
                PATH_FALLBACK,
                null
        );
    }

    private static boolean isValidResponse(ScoreResponse response) {
        return response.score() != null
                && Double.isFinite(response.score())
                && response.score() >= 0.0
                && response.score() <= 1.0
                && response.category() != null
                && !response.category().isBlank();
    }

    /**
     * Minimal, dependency-free circuit breaker. Closed by default (so behaviour is unchanged until repeated outages
     * occur): after {@code failureThreshold} consecutive transport failures it opens for {@code cooldownMillis}, during
     * which {@link #allowRequest()} returns {@code false} and the adapter short-circuits to the rule-based fallback.
     * Once the cooldown elapses a single trial request is allowed (half-open); its success closes the breaker, its
     * failure re-opens it for another cooldown. All methods are synchronized — the adapter is a shared singleton.
     */
    static final class CircuitBreaker {

        private final int failureThreshold;
        private final long cooldownMillis;
        private final java.util.function.LongSupplier clockMillis;
        private int consecutiveFailures;
        private long openUntilMillis; // 0 == closed

        CircuitBreaker(int failureThreshold, long cooldownMillis, java.util.function.LongSupplier clockMillis) {
            this.failureThreshold = Math.max(1, failureThreshold);
            this.cooldownMillis = Math.max(0L, cooldownMillis);
            this.clockMillis = clockMillis;
        }

        synchronized boolean allowRequest() {
            if (openUntilMillis == 0L) {
                return true; // closed
            }
            return clockMillis.getAsLong() >= openUntilMillis; // open until cooldown elapses, then a half-open trial
        }

        synchronized void recordSuccess() {
            consecutiveFailures = 0;
            openUntilMillis = 0L;
        }

        synchronized void recordFailure() {
            consecutiveFailures++;
            if (consecutiveFailures >= failureThreshold) {
                openUntilMillis = clockMillis.getAsLong() + cooldownMillis;
            }
        }
    }

    record ScoreRequest(String text, String contentType) {
    }

    record ScoreSignals(
            Double modelScore,
            Double regexScore,
            List<String> regexHits
    ) {
    }

    record ScoreResponse(
            Double score,
            String riskLevel,
            String category,
            ScoreSignals signals,
            String model
    ) {
    }
}
