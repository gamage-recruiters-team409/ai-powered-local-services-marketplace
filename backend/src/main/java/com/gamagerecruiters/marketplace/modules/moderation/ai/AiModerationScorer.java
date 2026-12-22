package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.AiSignals;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * Orchestrates AI-004 scoring for the moderation queue (FR-ADM-005, SRS 12.5/12.6).
 *
 * <p>Pipeline: feature-flag gate → {@link PiiRedactor} (SEC-024, redact before scoring) → {@link AiModerationPort}
 * (phase-1 rule-based) → schema validation → log to {@code ai_interaction_logs}. Advisory only: it returns a score and
 * signals but never hides content. If scoring is disabled or fails, it returns {@link AiAssessment#notScored()} and the
 * caller still opens the case (fallback).</p>
 */
@Service
public class AiModerationScorer {

    public static final String FEATURE_ID = "AI-004";

    private static final Logger log = LoggerFactory.getLogger(AiModerationScorer.class);

    private final AiModerationPort port;
    private final PiiRedactor redactor;
    private final AiInteractionLogRepository logRepository;
    private final PlatformSettingsService platformSettings;
    private final boolean enabled;
    private final double defaultFlagThreshold;
    private final double defaultHighRiskThreshold;
    private final Clock clock;

    @Autowired
    public AiModerationScorer(AiModerationPort port, PiiRedactor redactor, AiInteractionLogRepository logRepository,
                             PlatformSettingsService platformSettings,
                             @Value("${app.ai.moderation.enabled:true}") boolean enabled,
                             @Value("${app.ai.moderation.flag-threshold:0.60}") double defaultFlagThreshold,
                             @Value("${app.ai.moderation.high-risk-threshold:0.85}") double defaultHighRiskThreshold) {
        this(port, redactor, logRepository, platformSettings, enabled, defaultFlagThreshold, defaultHighRiskThreshold,
                Clock.systemUTC());
    }

    AiModerationScorer(AiModerationPort port, PiiRedactor redactor, AiInteractionLogRepository logRepository,
                       PlatformSettingsService platformSettings, boolean enabled, double defaultFlagThreshold,
                       double defaultHighRiskThreshold, Clock clock) {
        this.port = port;
        this.redactor = redactor;
        this.logRepository = logRepository;
        this.platformSettings = platformSettings;
        this.enabled = enabled;
        this.defaultFlagThreshold = defaultFlagThreshold;
        this.defaultHighRiskThreshold = defaultHighRiskThreshold;
        this.clock = clock;
    }

    /** True when the moderation scorer feature flag is on. */
    public boolean isEnabled() {
        return enabled;
    }

    /** Resolves the flag / high-risk thresholds from platform settings, falling back to config defaults. */
    public ModerationThresholds thresholds() {
        double flag = platformSettings == null ? defaultFlagThreshold
                : platformSettings.getDouble("ai_flag_threshold", defaultFlagThreshold);
        double highRisk = platformSettings == null ? defaultHighRiskThreshold
                : platformSettings.getDouble("ai_high_risk_threshold", defaultHighRiskThreshold);
        return new ModerationThresholds(flag, highRisk);
    }

    /**
     * Scores {@code rawText}. Never throws: any failure is logged and returns {@link AiAssessment#notScored()} so the
     * calling report flow still succeeds (SRS 12.6 fallback).
     */
    public AiAssessment score(String rawText, ContentType contentType) {
        long startedAt = System.currentTimeMillis();
        String inputHash = "REDACTION_UNAVAILABLE";
        PiiRedactor.RedactionResult redaction;
        try {
            // SEC-024: Always redact PII before generating any persistent input hash or scoring.
            redaction = redactor.redact(rawText);
            inputHash = hash(redaction.maskedText());
        } catch (RuntimeException ex) {
            log.warn("event=AI_MODERATION_REDACTION_FAILED feature={} contentType={} cause={}", FEATURE_ID, contentType,
                    ex.getClass().getSimpleName());
            record(FEATURE_ID, inputHash, elapsed(startedAt),
                    enabled ? AiInteractionLog.Outcome.ERROR : AiInteractionLog.Outcome.DISABLED, true, null, null);
            return AiAssessment.notScored();
        }

        if (!enabled) {
            record(FEATURE_ID, inputHash, elapsed(startedAt), AiInteractionLog.Outcome.DISABLED, true, null, null);
            return AiAssessment.notScored();
        }

        try {
            ModerationScore score = port.scoreContent(redaction.maskedText(), contentType);

            if (score == null || !score.isValid()) {
                log.warn("event=AI_MODERATION_INVALID_OUTPUT feature={} contentType={}", FEATURE_ID, contentType);
                record(FEATURE_ID, inputHash, elapsed(startedAt), AiInteractionLog.Outcome.INVALID_OUTPUT, true,
                        null, null);
                return AiAssessment.notScored();
            }

            // regexMatched / matchedPatterns are taken from the adapter's view of the redacted text; the redactor's own
            // matches are the same spans, so the two agree. We surface the adapter's result as the authoritative signal.
            AiSignals signals = new AiSignals(score.category(), score.score(), score.regexMatched(),
                    score.matchedPatterns(), score.modelScore(), score.regexScore(), score.matchedPatterns());
            // Provenance comes from the adapter: the model path logs path=model + modelVersion; a rule-based result
            // (default path, or the fallback that stood in for a failed model call) logs path=rule-based. A fallback is
            // therefore never recorded as a model assessment (SEC/validation requirement).
            record(FEATURE_ID, inputHash, elapsed(startedAt), AiInteractionLog.Outcome.SUCCESS, score.fallbackUsed(),
                    score.path(), score.modelVersion());
            return AiAssessment.of(score.score(), signals, score.path());
        } catch (RuntimeException ex) {
            log.warn("event=AI_MODERATION_FAILED feature={} contentType={} cause={}", FEATURE_ID, contentType,
                    ex.getClass().getSimpleName());
            record(FEATURE_ID, inputHash, elapsed(startedAt), AiInteractionLog.Outcome.ERROR, true, null, null);
            return AiAssessment.notScored();
        }
    }

    private void record(String feature, String inputHash, long latencyMs, AiInteractionLog.Outcome outcome,
                        boolean fallbackUsed, String path, String modelVersion) {
        try {
            logRepository.insert(new AiInteractionLog(feature, inputHash, latencyMs, outcome, fallbackUsed,
                    path, modelVersion, clock.instant()));
        } catch (RuntimeException ex) {
            // Logging the AI call must never break moderation.
            log.warn("event=AI_INTERACTION_LOG_FAILED feature={} cause={}", feature, ex.getClass().getSimpleName());
        }
    }

    private long elapsed(long startedAt) {
        return System.currentTimeMillis() - startedAt;
    }

    private static String hash(String text) {
        if (text == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
