package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Wire contract for the external AI-004 model service ({@code POST {model-service.url}/score}). Mirrors the FastAPI
 * response exactly:
 *
 * <pre>
 * { "score":0.95, "riskLevel":"HIGH_RISK", "category":"off_platform",
 *   "signals":{ "modelScore":0.29, "regexScore":0.95, "regexHits":["phone","off_platform"] },
 *   "model":"cnn-v1+regex" }
 * </pre>
 *
 * <p>{@code score} is a nullable {@link Double} so a missing/null score deserialises cleanly (rather than throwing) and
 * is then rejected by validation into a rule-based fallback. Unknown fields are ignored so the service can add fields
 * without breaking the Java side; every field the service does send is bound, so a valid response never silently falls
 * back.</p>
 *
 * @param score     combined risk score in [0, 1]; nullable so validation, not deserialisation, rejects a missing score
 * @param riskLevel service risk band (advisory label, e.g. HIGH_RISK)
 * @param category  dominant risk category (e.g. off_platform)
 * @param signals   model/regex sub-scores and the concrete regex hits
 * @param model     the model id / version string (e.g. {@code cnn-v1+regex})
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ScoreResponse(
        Double score,
        String riskLevel,
        String category,
        Signals signals,
        String model
) {

    /**
     * The {@code signals} object: the model sub-score, the regex sub-score and the concrete regex hit names.
     *
     * @param modelScore model-only score in [0, 1]
     * @param regexScore regex-only score in [0, 1]
     * @param regexHits  names of the regex patterns that matched (never null once normalised)
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Signals(
            Double modelScore,
            Double regexScore,
            List<String> regexHits
    ) {
        public Signals {
            regexHits = regexHits == null ? List.of() : List.copyOf(regexHits);
        }
    }

    /** The regex hits, or an empty list when {@code signals} (or its hits) were absent. */
    public List<String> regexHits() {
        return signals == null ? List.of() : signals.regexHits();
    }
}
