package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.util.List;

/**
 * The AI-004 assistance panel for a case (advisory). When {@code available} is false the content was never scored
 * (feature off, scorer unavailable, or scoring failed) and the score fields are null — the moderator still decides.
 *
 * @param available        true when an AI score is attached to the case
 * @param score            risk score 0..1, or null
 * @param intentLabel      dominant risk category, or null
 * @param intentConfidence confidence 0..1, or null
 * @param regexMatched     true when contact-data patterns matched
 * @param matchedPatterns  names of matched contact-data patterns (never null)
 * @param flagged          score at or above the flag threshold
 * @param highRisk         score at or above the high-risk threshold
 * @param advisoryNote     a short human-readable advisory ("Advisory only — a moderator decides.")
 */
public record AiAssistanceView(
        boolean available,
        Double score,
        String intentLabel,
        Double intentConfidence,
        boolean regexMatched,
        List<String> matchedPatterns,
        boolean flagged,
        boolean highRisk,
        String advisoryNote,
        String riskLevel,
        String category,
        String path,
        Double modelScore,
        Double regexScore,
        List<String> regexHits
) {
    public AiAssistanceView {
        matchedPatterns = matchedPatterns == null ? List.of() : List.copyOf(matchedPatterns);
        regexHits = regexHits == null ? matchedPatterns : List.copyOf(regexHits);
    }

    public AiAssistanceView(boolean available, Double score, String intentLabel, Double intentConfidence,
                            boolean regexMatched, List<String> matchedPatterns, boolean flagged,
                            boolean highRisk, String advisoryNote) {
        this(available, score, intentLabel, intentConfidence, regexMatched, matchedPatterns, flagged, highRisk,
                advisoryNote, null, intentLabel, null, null, null, matchedPatterns);
    }
}
