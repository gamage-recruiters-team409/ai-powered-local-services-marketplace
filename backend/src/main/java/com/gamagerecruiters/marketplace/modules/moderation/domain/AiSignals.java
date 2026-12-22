package com.gamagerecruiters.marketplace.modules.moderation.domain;

import java.util.List;

/**
 * Advisory AI signals attached to a case by the AI-004 scorer (phase-1 rule-based). Never drives an automatic action;
 * a human moderator decides (BR-016). Mirrors the Figma panel: an intent label with confidence, and the
 * "Regex: Contact data extraction — Matched" flag plus the concrete patterns that matched.
 *
 * @param intentLabel      the dominant risk category the scorer inferred (e.g. CONTACT_SHARING, ABUSE, SPAM, FRAUD, CLEAN)
 * @param intentConfidence 0..1 confidence in {@code intentLabel}
 * @param regexMatched     true when any high-precision contact-data pattern matched
 * @param matchedPatterns  the names of the patterns that matched (e.g. PHONE, EMAIL, WHATSAPP), never null
 */
public record AiSignals(
        String intentLabel,
        Double intentConfidence,
        boolean regexMatched,
        List<String> matchedPatterns,
        Double modelScore,
        Double regexScore,
        List<String> regexHits
) {
    public AiSignals {
        matchedPatterns = matchedPatterns == null ? List.of() : List.copyOf(matchedPatterns);
        regexHits = regexHits == null ? matchedPatterns : List.copyOf(regexHits);
    }

    public AiSignals(String intentLabel, Double intentConfidence, boolean regexMatched, List<String> matchedPatterns) {
        this(intentLabel, intentConfidence, regexMatched, matchedPatterns,
                null, regexMatched ? intentConfidence : 0.0, matchedPatterns);
    }
}
