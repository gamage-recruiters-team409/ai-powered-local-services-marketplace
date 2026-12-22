package com.gamagerecruiters.marketplace.modules.moderation.ai;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * AI-004 content-risk scoring contract (the SRS AiService moderation port). The phase-1 implementation is a
 * deterministic rule-based adapter; a future ML/LLM adapter can be swapped in behind the same interface without the
 * callers changing. Implementations must treat the input as already PII-redacted by the caller (SEC-024): the port
 * never performs redaction itself, so no raw PII is ever handed to a model.
 *
 * <p>Scoring is advisory. It never hides or removes content — a human moderator decides (BR-016, SRS 12.5).</p>
 */
public interface AiModerationPort {

    /**
     * Scores already-redacted {@code redactedText}. Must be deterministic for a given input in phase-1.
     *
     * @param redactedText the content text with PII already masked by {@link PiiRedactor}
     * @param contentType  the kind of content being scored
     * @return a non-null {@link ModerationScore}
     */
    ModerationScore scoreContent(String redactedText, ContentType contentType);
}
