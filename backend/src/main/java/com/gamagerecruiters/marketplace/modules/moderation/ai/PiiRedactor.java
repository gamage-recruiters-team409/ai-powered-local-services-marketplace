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

    // Emails first (so the local part is not later mistaken for a phone number), then handles, booking refs/dates and
    // number-word phones. The digit-run phone rule is handled separately (see PHONE_DIGITS) because it must count the
    // actual digits, not characters, before masking.
    private static final List<Rule> RULES = List.of(
            new Rule("EMAIL",
                    Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"),
                    "[email]", true),
            // DEF-004: obfuscated email such as "kamal [at] gmail [dot] com", "kamal (at) gmail (dot) com" or
            // "kamal at gmail dot com" — local word, an at-token, a domain word, a dot-token and a TLD.
            new Rule("EMAIL",
                    Pattern.compile("(?i)\\b[A-Za-z0-9._%+\\-]+\\s+[\\[(]?\\s*(?:at|@)\\s*[\\])]?\\s+"
                            + "[A-Za-z0-9.\\-]+\\s+[\\[(]?\\s*(?:dot|\\.)\\s*[\\])]?\\s+[A-Za-z]{2,}\\b"),
                    "[email]", true),
            new Rule("URL",
                    Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+"),
                    "[link]", false),
            // WhatsApp/Telegram/Viber/imo plus (DEF-004) social/app handles, matched as whole words.
            new Rule("WHATSAPP",
                    Pattern.compile("(?i)\\b(whats\\s?app|w\\.?a\\.?p|telegram|viber|imo|"
                            + "facebook|fb|instagram|insta|ig|tiktok)\\b"),
                    "[app]", true),
            // DEF-003: neutralise the platform's own booking references and ISO dates BEFORE the phone rule, so their
            // digit runs are never mistaken for phone numbers. These are platform data, not a contact signal.
            new Rule("BOOKING_REF",
                    Pattern.compile("(?i)\\bBK-\\d{8}-[A-Z0-9]{6}\\b"),
                    "[ref]", false),
            new Rule("ISO_DATE",
                    Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b"),
                    "[date]", false),
            // DEF-004: phone written as number words, e.g. "seven seven one two three four five six seven" (7+ words).
            new Rule("PHONE",
                    Pattern.compile("(?i)\\b(?:(?:zero|oh|one|two|three|four|five|six|seven|eight|nine)[\\s,\\-]+){6,}"
                            + "(?:zero|oh|one|two|three|four|five|six|seven|eight|nine)\\b"),
                    "[phone]", true)
    );

    // DEF-003: digit-run phone numbers: Sri Lankan local (0xx xxxxxxx) and international (+94 / long digit runs),
    // tolerant of spaces, dashes and dots between groups. The pattern counts characters, so a run only counts (and is
    // only masked) when it contains at least MIN_PHONE_DIGITS actual digits — this keeps booking refs, ISO dates and
    // prices (e.g. "LKR 2,800", "unit 12B", "45/2", "code 1045") from being flagged as phones.
    private static final Pattern PHONE_DIGITS =
            Pattern.compile("(?<!\\d)(?:\\+?\\d[\\d\\-.\\s]{7,}\\d)(?!\\d)");
    private static final int MIN_PHONE_DIGITS = 9;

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
                    "", true),
            // DEF-004: phrases that steer payment off-platform. Flagged, not masked.
            new Rule("TRANSFER_OFF_PLATFORM",
                    Pattern.compile("(?i)\\btransfer\\s+(it\\s+|the\\s+money\\s+)?to\\s+my\\s+(bank|account)\\b"),
                    "", true),
            new Rule("AVOID_APP",
                    Pattern.compile("(?i)\\b(don'?t|do\\s+not)\\s+(use|pay\\s+through)\\s+the\\s+app\\b"),
                    "", true),
            new Rule("PAY_DIRECTLY",
                    Pattern.compile("(?i)\\bpay\\s+me\\s+directly\\b"),
                    "", true),
            new Rule("PAY_DIRECTLY",
                    Pattern.compile("(?i)\\bgive\\s+me\\s+the\\s+money\\s+(when|after|directly)\\b"),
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

        // DEF-003: digit-run phones. Only a run with at least MIN_PHONE_DIGITS actual digits counts and is masked;
        // shorter runs (prices, unit numbers, codes) and the already-neutralised booking refs/dates are left intact.
        Matcher pm = PHONE_DIGITS.matcher(working);
        StringBuilder sb = new StringBuilder();
        boolean phoneMatched = false;
        while (pm.find()) {
            String span = pm.group();
            long digits = span.chars().filter(Character::isDigit).count();
            if (digits >= MIN_PHONE_DIGITS) {
                phoneMatched = true;
                pm.appendReplacement(sb, Matcher.quoteReplacement("[phone]"));
            } else {
                pm.appendReplacement(sb, Matcher.quoteReplacement(span));
            }
        }
        pm.appendTail(sb);
        working = sb.toString();
        if (phoneMatched) {
            matched.add("PHONE");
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
