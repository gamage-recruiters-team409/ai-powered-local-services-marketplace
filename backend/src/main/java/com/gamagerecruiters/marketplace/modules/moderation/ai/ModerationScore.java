package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.util.List;

/**
 * The AI-004 scorer's output for one piece of content. Advisory only.
 *
 * <p>Besides the risk assessment it carries provenance for {@code ai_interaction_logs}: which {@code path} produced it
 * ({@value #PATH_MODEL} vs {@value #PATH_RULE_BASED}), whether that was a {@code fallbackUsed} (the model path failed
 * and the rule-based adapter stood in), and the {@code modelVersion} id when the external model answered. The
 * rule-based adapter leaves {@code path=rule-based}, {@code fallbackUsed=false}, {@code modelVersion=null}.</p>
 *
 * @param score           risk score in [0, 1]
 * @param category        dominant risk category (CONTACT_SHARING, ABUSE, SPAM, FRAUD, or CLEAN)
 * @param regexMatched    true when any high-precision contact-data pattern matched
 * @param matchedPatterns names of the contact-data patterns that matched (never null)
 * @param path            which adapter produced the score ({@value #PATH_MODEL} or {@value #PATH_RULE_BASED})
 * @param fallbackUsed    true when the model path was attempted but the rule-based adapter produced this score
 * @param modelVersion    the external model id when {@code path=model}, otherwise null
 */
public record ModerationScore(
        double score,
        String category,
        boolean regexMatched,
        List<String> matchedPatterns,
        String path,
        boolean fallbackUsed,
        String modelVersion,
        Double modelScore,
        Double regexScore
) {

    public static final String PATH_MODEL = "model";
    public static final String PATH_RULE_BASED = "rule-based";

    public ModerationScore {
        matchedPatterns = matchedPatterns == null ? List.of() : List.copyOf(matchedPatterns);
    }

    public ModerationScore(double score, String category, boolean regexMatched, List<String> matchedPatterns,
                           String path, boolean fallbackUsed, String modelVersion) {
        this(score, category, regexMatched, matchedPatterns, path, fallbackUsed, modelVersion,
                null, PATH_RULE_BASED.equals(path) ? score : null);
    }

    /**
     * Rule-based result (the phase-1 default path): {@code path=rule-based}, {@code fallbackUsed=false},
     * {@code modelVersion=null}.
     */
    public ModerationScore(double score, String category, boolean regexMatched, List<String> matchedPatterns) {
        this(score, category, regexMatched, matchedPatterns, PATH_RULE_BASED, false, null, null, score);
    }

    /** The external-model result: {@code path=model}, {@code fallbackUsed=false}, carrying the model id. */
    public static ModerationScore fromModel(double score, String category, boolean regexMatched,
                                            List<String> matchedPatterns, String modelVersion) {
        return new ModerationScore(score, category, regexMatched, matchedPatterns, PATH_MODEL, false, modelVersion,
                score, null);
    }

    /** The external-model result with sub-scores: {@code path=model}, {@code fallbackUsed=false}. */
    public static ModerationScore fromModel(double score, String category, boolean regexMatched,
                                            List<String> matchedPatterns, String modelVersion,
                                            Double modelScore, Double regexScore) {
        return new ModerationScore(score, category, regexMatched, matchedPatterns, PATH_MODEL, false, modelVersion,
                modelScore, regexScore);
    }

    /**
     * Re-tags a rule-based {@code base} score as the fallback that stood in for a failed model call:
     * {@code path=rule-based}, {@code fallbackUsed=true}, {@code modelVersion=null}.
     */
    public static ModerationScore ruleBasedFallback(ModerationScore base) {
        return new ModerationScore(base.score(), base.category(), base.regexMatched(), base.matchedPatterns(),
                PATH_RULE_BASED, true, null, null, base.score());
    }

    /** True when the output passes the AI-004 schema (score in range, category present). */
    public boolean isValid() {
        return score >= 0.0 && score <= 1.0 && category != null && !category.isBlank();
    }
}
