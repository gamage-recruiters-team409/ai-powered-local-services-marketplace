package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

/** The phase-1 rule-based scorer operates on the already-redacted text (mask tokens + phrases + keyword lists). */
class RuleBasedAiModerationAdapterTest {

    private final PiiRedactor redactor = new PiiRedactor();
    private final RuleBasedAiModerationAdapter adapter = new RuleBasedAiModerationAdapter();

    private ModerationScore scoreRaw(String raw) {
        return adapter.scoreContent(redactor.redact(raw).maskedText(), ContentType.MESSAGE);
    }

    @Test
    void contactDataScoresHighAndIsCategorisedAsContactSharing() {
        ModerationScore score = scoreRaw("call me on 0771234567");
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CONTACT);
        assertThat(score.score()).isGreaterThanOrEqualTo(0.85);
        assertThat(score.regexMatched()).isTrue();
        assertThat(score.matchedPatterns()).contains("PHONE");
    }

    @Test
    void abusiveLanguageIsFlaggedAsAbuse() {
        ModerationScore score = scoreRaw("you are an idiot and a loser");
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_ABUSE);
        assertThat(score.score()).isGreaterThanOrEqualTo(0.60);
    }

    @Test
    void fraudKeywordsAreFlaggedAsFraud() {
        ModerationScore score = scoreRaw("send advance payment via gift card first");
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_FRAUD);
    }

    @Test
    void cleanContentScoresZeroAndClean() {
        ModerationScore score = scoreRaw("Great service, thank you very much");
        assertThat(score.category()).isEqualTo(RuleBasedAiModerationAdapter.CATEGORY_CLEAN);
        assertThat(score.score()).isEqualTo(0.0);
        assertThat(score.regexMatched()).isFalse();
    }

    @Test
    void isDeterministic() {
        assertThat(scoreRaw("whatsapp me outside the platform").score())
                .isEqualTo(scoreRaw("whatsapp me outside the platform").score());
    }

    @Test
    void outputPassesSchemaValidation() {
        assertThat(scoreRaw("0771234567").isValid()).isTrue();
    }
}
