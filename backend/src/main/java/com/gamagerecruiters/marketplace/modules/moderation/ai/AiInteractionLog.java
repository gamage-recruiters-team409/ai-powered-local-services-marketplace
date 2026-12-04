package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One AI-004 scoring call, in {@code ai_interaction_logs} (SRS 12.6 observability). Stores only a one-way hash of the
 * input (never the text itself, never PII), the feature id, latency, the outcome and whether the queue fell back to no
 * score. Retained 90 days via a TTL index on {@code createdAt}.
 */
@Document(collection = AiInteractionLog.COLLECTION)
public class AiInteractionLog {

    public static final String COLLECTION = "ai_interaction_logs";

    public enum Outcome {
        SUCCESS,
        INVALID_OUTPUT,
        DISABLED,
        ERROR
    }

    @Id
    private String id;
    private String feature;
    /** SHA-256 hash of the redacted input, so repeated content can be correlated without storing it. */
    private String inputHash;
    private long latencyMs;
    private Outcome outcome;
    private boolean fallbackUsed;
    /** Which scoring path answered: "model", "rule-based", or null when nothing was scored (disabled/redaction error). */
    private String path;
    /** External model id/version when the model path answered, otherwise null. Never contains text or PII. */
    private String modelVersion;
    private Instant createdAt;

    protected AiInteractionLog() {
    }

    public AiInteractionLog(String feature, String inputHash, long latencyMs, Outcome outcome, boolean fallbackUsed,
                            Instant createdAt) {
        this(feature, inputHash, latencyMs, outcome, fallbackUsed, null, null, createdAt);
    }

    public AiInteractionLog(String feature, String inputHash, long latencyMs, Outcome outcome, boolean fallbackUsed,
                            String path, String modelVersion, Instant createdAt) {
        this.feature = feature;
        this.inputHash = inputHash;
        this.latencyMs = latencyMs;
        this.outcome = outcome;
        this.fallbackUsed = fallbackUsed;
        this.path = path;
        this.modelVersion = modelVersion;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public String getFeature() {
        return feature;
    }

    public String getInputHash() {
        return inputHash;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public boolean isFallbackUsed() {
        return fallbackUsed;
    }

    public String getPath() {
        return path;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
