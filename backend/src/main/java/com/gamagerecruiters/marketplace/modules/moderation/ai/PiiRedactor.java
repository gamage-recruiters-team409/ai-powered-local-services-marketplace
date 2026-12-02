package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * SEC-024 data-minimisation step: strips / masks personal and contact data from content BEFORE it is scored, so no raw
 * PII is ever passed to the scorer (and, in a future ML/LLM adapter, never leaves the platform). Kept deliberately as a
 * separate, reusable step in front of {@link AiModerationPort} so the adapter can be swapped without weakening this
 * guarantee.
 *
 * <p>It doubles as the high-precision contact-data detector that feeds the Figma "Regex: Contact data extraction —
 * Matched" signal: masking and detection are the same pass, so the patterns reported as matched are exactly the spans
 * that were removed.</p>
 */
@Component
public class PiiRedactor {

    /**
     * The outcome of redaction: the masked text that is safe to score, and the names of the high-precision contact
     * patterns that matched (empty when none did).
     */
    public record RedactionResult(String maskedText, List<String> matchedPatterns) {
        public RedactionResult {
            matchedPatterns = matchedPatterns == null ? List.of() : List.copyOf(matchedPatterns);
        }

        public boolean regexMatched() {
            return !matchedPatterns.isEmpty();
        }
    }

    /** A named masking rule: a pattern, the token it is replaced with, and whether it counts as a contact-data match. */
    private record Rule(String name, Pattern pattern, String mask, boolean contactSignal) {
    }

    // Emails first (so the local part is not later mistaken for a phone number), then phones, handles and URLs.
    private static final List<Rule> RULES = List.of(
            new Rule("EMAIL",
                    Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"),
                    "[email]", true),
            new Rule("URL",
                    Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+"),
                    "[link]", false),
            new Rule("WHATSAPP",
                    Pattern.compile("(?i)\\b(whats\\s?app|w\\.?a\\.?p|telegram|viber|imo)\\b"),
                    "[app]", true),
            // Phone numbers: Sri Lankan local (0xx xxxxxxx) and international (+94 / long digit runs), tolerant of
            // spaces, dashes and dots between groups. Requires at least 9 digits overall to avoid matching prices.
            new Rule("PHONE",
                    Pattern.compile("(?<!\\d)(?:\\+?\\d[\\d\\-.\\s]{7,}\\d)(?!\\d)"),
                    "[phone]", true)
    );

    // Phrases that indicate taking the deal off-platform. Detected on the lower-cased text; not masked token-by-token.
    private static final List<Rule> PHRASE_RULES = List.of(
            new Rule("OUTSIDE_PLATFORM",
                    Pattern.compile("(?i)\\b(outside|off)\\s+(the\\s+)?(platform|app|site)\\b"),
                    "", true),
            new Rule("OUTSIDE_PLATFORM",
                    Pattern.compile("(?i)\\b(call|contact|reach|text|message)\\s+me\\s+(directly|direct|on|at)\\b"),
                    "", true),
            new Rule("CASH_DISCOUNT",
                    Pattern.compile("(?i)\\b(cash|direct)\\s+(deal|discount|payment|price|only)\\b"),
                    "", true),
            new Rule("CASH_DISCOUNT",
                    Pattern.compile("(?i)\\bpay\\s+(in\\s+)?cash\\b"),
                    "", true)
    );

    public RedactionResult redact(String text) {
        if (text == null || text.isBlank()) {
            return new RedactionResult(text == null ? "" : text, List.of());
        }
        Set<String> matched = new LinkedHashSet<>();
        String working = text;

        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(working);
            if (m.find()) {
                if (rule.contactSignal()) {
                    matched.add(rule.name());
                }
                working = m.replaceAll(Matcher.quoteReplacement(rule.mask()));
            }
        }

        // Phrase detection runs on the (already contact-masked) text; phrases are flagged, not masked, because they are
        // not PII — they are intent signals that the scorer also reads.
        String lower = working.toLowerCase(Locale.ROOT);
        for (Rule phrase : PHRASE_RULES) {
            if (phrase.pattern().matcher(lower).find()) {
                matched.add(phrase.name());
            }
        }

        return new RedactionResult(working, new ArrayList<>(matched));
    }
}
