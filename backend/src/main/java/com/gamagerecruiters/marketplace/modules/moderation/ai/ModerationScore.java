package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.util.List;

/**
 * The AI-004 scorer's output for one piece of content. Advisory only.
 *
 * @param score           risk score in [0, 1]
 * @param category        dominant risk category (CONTACT_SHARING, ABUSE, SPAM, FRAUD, or CLEAN)
 * @param regexMatched    true when any high-precision contact-data pattern matched
 * @param matchedPatterns names of the contact-data patterns that matched (never null)
 */
public record ModerationScore(
        double score,
        String category,
        boolean regexMatched,
        List<String> matchedPatterns,
        boolean fallbackUsed,
        String path,
        String modelVersion
) {
    public ModerationScore {
        matchedPatterns = matchedPatterns == null ? List.of() : List.copyOf(matchedPatterns);
    }

    public ModerationScore(double score, String category, boolean regexMatched, List<String> matchedPatterns) {
        this(score, category, regexMatched, matchedPatterns, false, "rule-based", null);
    }

    /** True when the output passes the AI-004 schema (score in range, category present). */
    public boolean isValid() {
        return score >= 0.0 && score <= 1.0 && category != null && !category.isBlank();
    }
}
