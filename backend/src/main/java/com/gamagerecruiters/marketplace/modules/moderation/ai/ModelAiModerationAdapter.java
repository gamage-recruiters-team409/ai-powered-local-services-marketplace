package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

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

    /** Risk floor applied when the trusted upstream redaction signal shows contact sharing (matches the service regexScore). */
    static final double CONTACT_RISK_FLOOR = 0.95;

    /** Generic label for the binary CNN's FLAG class — it must not imply a multi-class ABUSE/SPAM/FRAUD prediction. */
    static final String CATEGORY_FLAGGED = "FLAGGED";

    // Supported values of the FastAPI /score contract. Anything outside these -> rule-based fallback (never a model
    // assessment), so a malformed or unexpected response can never be logged as path=model.
    private static final Set<String> SUPPORTED_RISK_LEVELS = Set.of("SAFE", "FLAG", "HIGH_RISK");
    private static final Set<String> SUPPORTED_HITS = Set.of("phone", "email", "off_platform");

    /** FastAPI category -> existing moderation domain/UI label (AiSignals.intentLabel). */
    private static final Map<String, String> CATEGORY_MAP = Map.of(
            "SAFE", RuleBasedAiModerationAdapter.CATEGORY_CLEAN,
            "FLAG", CATEGORY_FLAGGED,
            "OFF_PLATFORM", RuleBasedAiModerationAdapter.CATEGORY_CONTACT);

    // Off-platform intent phrases that survive redaction (they are flagged, not masked, upstream), mirrored from
    // PiiRedactor so the Java side can re-derive the trusted contact signal from the already-redacted text.
    private static final Pattern OFF_PLATFORM_PHRASE = Pattern.compile(
            "(?i)\\b(outside|off)\\s+(the\\s+)?(platform|app|site)\\b"
            + "|(?i)\\b(call|contact|reach|text|message)\\s+me\\s+(directly|direct|on|at)\\b"
            + "|(?i)\\b(cash|direct)\\s+(deal|discount|payment|price|only)\\b"
            + "|(?i)\\bpay\\s+(in\\s+)?cash\\b");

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
        // F3: tie the completion to the generation this request was admitted under, so a stale in-flight completion
        // cannot override a newer OPEN/HALF_OPEN transition.
        Admission admission = breaker.admit();
        if (!admission.admitted()) {
            log.warn("event=AI_MODEL_CIRCUIT_OPEN feature={} contentType={}", AiModerationScorer.FEATURE_ID,
                    contentType);
            return fallback(redactedText, contentType);
        }

        try {
            ScoreResponse response = call(redactedText, contentType);
            ModerationScore mapped = validateAndMap(response);
            if (mapped == null) {
                // Malformed / contract-violating response is a failure for the breaker, then a rule-based fallback.
                breaker.recordFailure(admission.generation());
                log.warn("event=AI_MODEL_INVALID_RESPONSE feature={} contentType={}", AiModerationScorer.FEATURE_ID,
                        contentType);
                return fallback(redactedText, contentType);
            }
            breaker.recordSuccess(admission.generation());
            // F1 defence in depth: keep a contact-sharing risk floor from the trusted upstream redaction signal, so a
            // redacted contact message stays high-risk even if the model score came back low.
            return applyContactFloor(mapped, redactedText);
        } catch (RuntimeException ex) {
            breaker.recordFailure(admission.generation());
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
     * Validates the response against the full AI-004 contract and maps it to the moderation domain. Only a response
     * that satisfies every rule becomes a model assessment; anything else returns null so the caller falls back to the
     * rule-based adapter (never recorded as {@code path=model}). Checked:
     * <ul>
     *   <li>combined {@code score} present, finite, within [0, 1];</li>
     *   <li>model provenance present and non-blank (reject null/missing model id);</li>
     *   <li>{@code category} one of SAFE / FLAG / OFF_PLATFORM, mapped to the domain label (the binary CNN never
     *       implies an unsupported ABUSE/SPAM/FRAUD class);</li>
     *   <li>{@code riskLevel} one of SAFE / FLAG / HIGH_RISK;</li>
     *   <li>{@code signals} present with {@code modelScore} and {@code regexScore} finite and within [0, 1];</li>
     *   <li>{@code regexHits} contain only supported identifiers (phone / email / off_platform).</li>
     * </ul>
     * An empty body deserialises to null and is rejected here.
     */
    private ModerationScore validateAndMap(ScoreResponse response) {
        if (response == null || response.score() == null || !inUnitRange(response.score())) {
            return null;
        }
        if (response.model() == null || response.model().isBlank()) {
            return null;
        }
        String mappedCategory = CATEGORY_MAP.get(response.category());
        if (mappedCategory == null) {
            return null;
        }
        if (response.riskLevel() == null || !SUPPORTED_RISK_LEVELS.contains(response.riskLevel())) {
            return null;
        }
        ScoreResponse.Signals signals = response.signals();
        if (signals == null
                || signals.modelScore() == null || !inUnitRange(signals.modelScore())
                || signals.regexScore() == null || !inUnitRange(signals.regexScore())) {
            return null;
        }
        List<String> hits = response.regexHits();
        if (!SUPPORTED_HITS.containsAll(hits)) {
            return null;
        }
        return ModerationScore.fromModel(response.score(), mappedCategory, !hits.isEmpty(), hits, response.model(),
                signals.modelScore(), signals.regexScore());
    }

    private static boolean inUnitRange(double value) {
        return Double.isFinite(value) && value >= 0.0 && value <= 1.0;
    }

    /**
     * F1: the trusted contact-sharing signal, re-derived from the already-redacted text — the redaction tokens the
     * upstream {@link PiiRedactor} produced ({@code [phone]}, {@code [email]}, {@code [app]}) plus the off-platform
     * phrases that survive redaction. Returns supported hit identifiers (phone / email / off_platform).
     */
    private List<String> contactHits(String redactedText) {
        String text = redactedText == null ? "" : redactedText;
        List<String> hits = new ArrayList<>();
        if (text.contains("[phone]")) {
            hits.add("phone");
        }
        if (text.contains("[email]")) {
            hits.add("email");
        }
        if (text.contains("[app]") || OFF_PLATFORM_PHRASE.matcher(text).find()) {
            hits.add("off_platform");
        }
        return hits;
    }

    /**
     * F1: combine the trusted upstream contact signal with the model result. When the redacted text shows contact
     * sharing, the final risk is floored at {@link #CONTACT_RISK_FLOOR} (max of the two) and the assessment is tagged
     * CONTACT_SHARING with the union of hits — so a redacted contact message keeps its deterministic high-risk signal
     * even if the model score was low. Stays a model-path assessment (model id preserved).
     */
    private ModerationScore applyContactFloor(ModerationScore model, String redactedText) {
        List<String> contact = contactHits(redactedText);
        if (contact.isEmpty()) {
            return model;
        }
        double floored = Math.max(model.score(), CONTACT_RISK_FLOOR);
        Set<String> merged = new LinkedHashSet<>(model.matchedPatterns());
        merged.addAll(contact);
        Double regexScore = model.regexScore() == null ? floored : Math.max(model.regexScore(), floored);
        return ModerationScore.fromModel(floored, RuleBasedAiModerationAdapter.CATEGORY_CONTACT, true,
                new ArrayList<>(merged), model.modelVersion(), model.modelScore(), regexScore);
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

    /** Admission ticket: whether the request may proceed, and the breaker generation it was admitted under. */
    record Admission(boolean admitted, long generation) {
    }

    /**
     * Minimal thread-safe circuit breaker. {@code failureThreshold} consecutive failures open it for {@code openMillis};
     * once that window passes a single half-open trial is allowed, whose success closes the breaker and whose failure
     * re-opens it.
     *
     * <p>F3: every state transition (open, half-open promotion, close) bumps a {@code generation}; a request is
     * admitted under the current generation and its completion only applies while that generation is still current.
     * A stale in-flight completion therefore cannot override a newer transition — e.g. a slow success admitted while
     * CLOSED cannot close a breaker that has since opened, and a stale failure cannot invalidate the authorized
     * half-open trial. Only the trial (admitted under the half-open generation) can decide recovery.</p>
     */
    private final class CircuitBreaker {
        private State state = State.CLOSED;
        private int consecutiveFailures;
        private long openedAt;
        private long generation;

        synchronized Admission admit() {
            if (state == State.OPEN && (clock.millis() - openedAt) >= openMillis) {
                // Cooldown elapsed -> promote to a single half-open trial under a fresh generation.
                state = State.HALF_OPEN;
                generation++;
                return new Admission(true, generation);
            }
            if (state == State.CLOSED) {
                return new Admission(true, generation);
            }
            // OPEN (still cooling) or HALF_OPEN (a trial is already out) -> reject.
            return new Admission(false, generation);
        }

        synchronized void recordSuccess(long admittedGeneration) {
            if (admittedGeneration != generation) {
                return; // stale completion from a superseded generation
            }
            consecutiveFailures = 0;
            if (state == State.HALF_OPEN) {
                state = State.CLOSED; // only the authorized trial recovers the breaker
                generation++;
            }
        }

        synchronized void recordFailure(long admittedGeneration) {
            if (admittedGeneration != generation) {
                return; // stale completion from a superseded generation
            }
            if (state == State.HALF_OPEN) {
                open(); // the trial failed -> straight back to OPEN for another cooldown
                return;
            }
            consecutiveFailures++;
            if (consecutiveFailures >= failureThreshold) {
                open();
            }
        }

        private void open() { // caller holds the monitor
            state = State.OPEN;
            openedAt = clock.millis();
            consecutiveFailures = 0;
            generation++;
        }

        synchronized State state() {
            if (state == State.OPEN && (clock.millis() - openedAt) >= openMillis) {
                return State.HALF_OPEN; // cooldown elapsed, trial not yet admitted
            }
            return state;
        }
    }

    /** Current circuit-breaker state (test / diagnostic helper). */
    State circuitState() {
        return breaker.state();
    }

    // --- F3 circuit-breaker test seam: drive admission/completion with explicit generations for deterministic tests ---
    Admission breakerAdmit() {
        return breaker.admit();
    }

    void breakerRecordSuccess(long admittedGeneration) {
        breaker.recordSuccess(admittedGeneration);
    }

    void breakerRecordFailure(long admittedGeneration) {
        breaker.recordFailure(admittedGeneration);
    }

    String scoreUrl() {
        return scoreUrl;
    }
}
