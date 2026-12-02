package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/**
 * Phase-1 deterministic AI-004 adapter (no external model). It scores the already-redacted text:
 *
 * <ul>
 *   <li>High-precision contact-data signal — the {@link PiiRedactor} mask tokens ({@code [phone]}, {@code [email]},
 *       {@code [app]}) and off-platform / cash-deal phrases — maps to the CONTACT_SHARING category. This is the
 *       Figma "Regex: Contact data extraction — Matched" signal.</li>
 *   <li>Keyword lists for ABUSE, SPAM and FRAUD contribute a risk score.</li>
 * </ul>
 *
 * The final score is the strongest category's weight (clamped to [0, 1]) and the category is that argmax. Deterministic:
 * the same input always yields the same output, so it is swappable for an ML/LLM adapter behind {@link AiModerationPort}
 * without changing callers.
 */
@Component
@ConditionalOnProperty(name = "app.ai.moderation.model.enabled", havingValue = "false", matchIfMissing = true)
public class RuleBasedAiModerationAdapter implements AiModerationPort {

    public static final String CATEGORY_CLEAN = "CLEAN";
    public static final String CATEGORY_CONTACT = "CONTACT_SHARING";
    public static final String CATEGORY_ABUSE = "ABUSE";
    public static final String CATEGORY_SPAM = "SPAM";
    public static final String CATEGORY_FRAUD = "FRAUD";

    // Mask tokens emitted by PiiRedactor -> the contact pattern they stand for.
    private static final List<String[]> CONTACT_TOKENS = List.of(
            new String[]{"[phone]", "PHONE"},
            new String[]{"[email]", "EMAIL"},
            new String[]{"[app]", "WHATSAPP"}
    );

    private static final Pattern OUTSIDE_PLATFORM = Pattern.compile(
            "(?i)\\b(outside|off)\\s+(the\\s+)?(platform|app|site)\\b"
            + "|(?i)\\b(call|contact|reach|text|message)\\s+me\\s+(directly|direct|on|at)\\b");
    private static final Pattern CASH_DISCOUNT = Pattern.compile(
            "(?i)\\b(cash|direct)\\s+(deal|discount|payment|price|only)\\b|(?i)\\bpay\\s+(in\\s+)?cash\\b");

    private static final Set<String> ABUSE_WORDS = Set.of(
            "idiot", "stupid", "moron", "scumbag", "trash", "worthless", "shut up", "loser",
            "hate you", "kill you", "ugly", "disgusting", "pathetic");
    private static final Set<String> SPAM_WORDS = Set.of(
            "buy now", "click here", "limited offer", "subscribe", "promo code", "free money",
            "visit my", "follow me", "best price guaranteed", "100% free");
    private static final Set<String> FRAUD_WORDS = Set.of(
            "advance payment", "wire transfer", "gift card", "bank details", "otp", "pin number",
            "send money first", "guaranteed refund", "crypto", "bitcoin", "investment opportunity");

    /** Default high base score for a direct contact-data (phone/email/app token) match. */
    public static final double DEFAULT_REGEX_BASE_SCORE = 0.90;

    private static final double ABUSE_WEIGHT = 0.70;
    private static final double FRAUD_WEIGHT = 0.75;
    private static final double SPAM_WEIGHT = 0.50;

    /** Weight for a direct contact-token hit; off-platform/cash phrases score one band lower. */
    private final double contactTokenWeight;
    private final double offPlatformPhraseWeight;

    @Autowired
    public RuleBasedAiModerationAdapter(
            @Value("${app.ai.moderation.regex.base-score:" + DEFAULT_REGEX_BASE_SCORE + "}") double regexBaseScore) {
        double clamped = Math.max(0.0, Math.min(1.0, regexBaseScore));
        this.contactTokenWeight = clamped;
        // Off-platform / cash-deal phrases are a slightly weaker signal than a concrete phone/email token.
        this.offPlatformPhraseWeight = Math.max(0.0, clamped - 0.10);
    }

    /** Test / default construction with the built-in base score. */
    public RuleBasedAiModerationAdapter() {
        this(DEFAULT_REGEX_BASE_SCORE);
    }

    @Override
    public ModerationScore scoreContent(String redactedText, ContentType contentType) {
        String text = redactedText == null ? "" : redactedText;
        String lower = text.toLowerCase(Locale.ROOT);

        Set<String> matchedPatterns = new LinkedHashSet<>();
        double contactScore = 0.0;
        for (String[] token : CONTACT_TOKENS) {
            if (lower.contains(token[0])) {
                matchedPatterns.add(token[1]);
                contactScore = Math.max(contactScore, contactTokenWeight);
            }
        }
        if (OUTSIDE_PLATFORM.matcher(lower).find()) {
            matchedPatterns.add("OUTSIDE_PLATFORM");
            contactScore = Math.max(contactScore, offPlatformPhraseWeight);
        }
        if (CASH_DISCOUNT.matcher(lower).find()) {
            matchedPatterns.add("CASH_DISCOUNT");
            contactScore = Math.max(contactScore, offPlatformPhraseWeight);
        }

        double abuseScore = containsAny(lower, ABUSE_WORDS) ? ABUSE_WEIGHT : 0.0;
        double fraudScore = containsAny(lower, FRAUD_WORDS) ? FRAUD_WEIGHT : 0.0;
        double spamScore = containsAny(lower, SPAM_WORDS) ? SPAM_WEIGHT : 0.0;

        // Dominant category = highest weight. Order on ties favours the more serious category.
        double best = contactScore;
        String category = contactScore > 0 ? CATEGORY_CONTACT : CATEGORY_CLEAN;
        if (fraudScore > best) {
            best = fraudScore;
            category = CATEGORY_FRAUD;
        }
        if (abuseScore > best) {
            best = abuseScore;
            category = CATEGORY_ABUSE;
        }
        if (spamScore > best) {
            best = spamScore;
            category = CATEGORY_SPAM;
        }

        double score = Math.max(0.0, Math.min(1.0, best));
        boolean regexMatched = !matchedPatterns.isEmpty();
        return new ModerationScore(score, category, regexMatched, new ArrayList<>(matchedPatterns));
    }

    private static boolean containsAny(String haystack, Set<String> needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
