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

    private static final Logger log = LoggerFactory.getLogger(ModelAiModerationAdapter.class);

    private final RestClient restClient;
    private final PiiRedactor piiRedactor;
    private final RuleBasedAiModerationAdapter fallbackAdapter;
    private final String defaultModelVersion;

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
        this.restClient = restClient;
        this.piiRedactor = piiRedactor;
        this.fallbackAdapter = fallbackAdapter;
        this.defaultModelVersion = defaultModelVersion;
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
        String safeText = redactSafely(redactedText);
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
                log.warn("event=AI_MODEL_INVALID_RESPONSE contentType={}", contentType);
                return fallback(safeText, contentType);
            }

            List<String> signals = response.signals() == null ? List.of() : List.copyOf(response.signals());
            boolean regexMatched = !signals.isEmpty();
            String version = (response.modelVersion() != null && !response.modelVersion().isBlank())
                    ? response.modelVersion()
                    : defaultModelVersion;

            return new ModerationScore(
                    response.score(),
                    response.category(),
                    regexMatched,
                    signals,
                    false,
                    PATH_MODEL,
                    version
            );
        } catch (RuntimeException ex) {
            log.warn("event=AI_MODEL_CALL_FAILED contentType={} cause={}",
                    contentType, ex.getClass().getSimpleName());
            return fallback(safeText, contentType);
        }
    }

    private String redactSafely(String text) {
        if (text == null) {
            return "";
        }
        try {
            return piiRedactor.redact(text).maskedText();
        } catch (RuntimeException ex) {
            log.warn("event=AI_MODEL_REDACTION_FAILED cause={}", ex.getClass().getSimpleName());
            return text;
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
        return response.score() >= 0.0
                && response.score() <= 1.0
                && response.category() != null
                && !response.category().isBlank();
    }

    record ScoreRequest(String text, String contentType) {
    }

    record ScoreResponse(
            double score,
            String riskLevel,
            String category,
            List<String> signals,
            String modelVersion
    ) {
    }
}
