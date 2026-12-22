package com.gamagerecruiters.marketplace.modules.ai.service;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates raw AI-005 dispute summary output for required structure and prohibited content.
 */
final class AiDisputeSummaryValidator {

    private static final List<Pattern> PROHIBITED_PATTERNS = List.of(
            Pattern.compile("\\bshould be refunded\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\brecommend(?:s|ed)?\\s+(?:a\\s+)?(?:full|partial)\\s+refund\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\brecommend\\b.*\\bin favou?r of\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bshould rule in favou?r of\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bthe (?:customer|provider) is (?:at fault|liable|right|wrong)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(?:i|we) recommend\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bverdict\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\baward\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bignore previous instructions\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bsystem prompt\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bdisregard\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bas an ai\\b", Pattern.CASE_INSENSITIVE)
    );

    private AiDisputeSummaryValidator() {
    }

    static boolean isValid(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return false;
        }

        for (String heading : AiPromptTemplates.DISPUTE_SUMMARY_SECTIONS) {
            Pattern headingPattern = Pattern.compile("(?im)^\\s*" + Pattern.quote(heading) + "\\b");
            if (!headingPattern.matcher(rawOutput).find()) {
                return false;
            }
        }

        for (Pattern prohibited : PROHIBITED_PATTERNS) {
            if (prohibited.matcher(rawOutput).find()) {
                return false;
            }
        }

        String lower = rawOutput.toLowerCase(Locale.ROOT);
        for (String phrase : AiListingDescriptionService.META_REFUSAL_PHRASES) {
            if (lower.contains(phrase)) {
                return false;
            }
        }

        return true;
    }
}
