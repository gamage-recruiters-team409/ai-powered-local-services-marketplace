package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PiiRedactorTest {

    private final PiiRedactor redactor = new PiiRedactor();

    @Test
    void masksPhoneNumbersAndFlagsThem() {
        PiiRedactor.RedactionResult result = redactor.redact("Call me on 077 123 4567 please");
        assertThat(result.maskedText()).doesNotContain("077").contains("[phone]");
        assertThat(result.matchedPatterns()).contains("PHONE");
        assertThat(result.regexMatched()).isTrue();
    }

    @Test
    void masksEmailBeforeScoring() {
        PiiRedactor.RedactionResult result = redactor.redact("reach me at john.doe@example.com");
        assertThat(result.maskedText()).doesNotContain("john.doe@example.com").contains("[email]");
        assertThat(result.matchedPatterns()).contains("EMAIL");
    }

    @Test
    void flagsWhatsappAndOffPlatformPhrases() {
        PiiRedactor.RedactionResult result = redactor.redact("Let's talk on WhatsApp, cash deal outside the platform");
        assertThat(result.matchedPatterns()).contains("WHATSAPP", "CASH_DISCOUNT", "OUTSIDE_PLATFORM");
    }

    @Test
    void cleanTextMatchesNothing() {
        PiiRedactor.RedactionResult result = redactor.redact("Thank you, the service was excellent and on time");
        assertThat(result.matchedPatterns()).isEmpty();
        assertThat(result.regexMatched()).isFalse();
        assertThat(result.maskedText()).isEqualTo("Thank you, the service was excellent and on time");
    }

    @Test
    void handlesNullAndBlank() {
        assertThat(redactor.redact(null).maskedText()).isEmpty();
        assertThat(redactor.redact("   ").matchedPatterns()).isEmpty();
    }
}
