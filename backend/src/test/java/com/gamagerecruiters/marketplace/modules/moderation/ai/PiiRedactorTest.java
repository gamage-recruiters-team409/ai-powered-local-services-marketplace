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

    // DEF-003: platform booking references and ISO dates must not be flagged as phones.
    @Test
    void doesNotFlagBookingReferenceAsPhone() {
        PiiRedactor.RedactionResult result = redactor.redact("Booking reference BK-20261209-3CKWF5, see you at 9.");
        assertThat(result.matchedPatterns()).doesNotContain("PHONE");
        assertThat(result.regexMatched()).isFalse();
        assertThat(result.maskedText()).contains("[ref]").doesNotContain("[phone]");
    }

    @Test
    void doesNotFlagIsoDateAsPhone() {
        PiiRedactor.RedactionResult result = redactor.redact("The appointment is on 2026-12-14 as agreed");
        assertThat(result.matchedPatterns()).doesNotContain("PHONE");
        assertThat(result.maskedText()).contains("[date]").doesNotContain("[phone]");
    }

    @Test
    void doesNotFlagPricesCodesOrUnitsAsPhones() {
        assertThat(redactor.redact("The total is LKR 2,800 for the job").matchedPatterns()).doesNotContain("PHONE");
        assertThat(redactor.redact("It is in unit 12B on floor 45/2").matchedPatterns()).doesNotContain("PHONE");
        assertThat(redactor.redact("Quote code 1045 at the counter").matchedPatterns()).doesNotContain("PHONE");
    }

    // DEF-003: real phone numbers must still be masked and flagged.
    @Test
    void stillMasksRealPhoneNumbersInVariousFormats() {
        for (String phone : new String[] {
                "0771234567", "077 123 4567", "+94 77 123 4567", "0 7 7 1 2 3 4 5 6 7"}) {
            PiiRedactor.RedactionResult result = redactor.redact("Call me on " + phone);
            assertThat(result.matchedPatterns()).as("phone: %s", phone).contains("PHONE");
            assertThat(result.maskedText()).as("phone: %s", phone).contains("[phone]");
        }
    }

    // DEF-004: off-platform contact signals.
    @Test
    void flagsObfuscatedEmail() {
        for (String email : new String[] {
                "kamal [at] gmail [dot] com", "kamal (at) gmail (dot) com", "kamal at gmail dot com"}) {
            PiiRedactor.RedactionResult result = redactor.redact("Reach me at " + email);
            assertThat(result.matchedPatterns()).as("email: %s", email).contains("EMAIL");
            assertThat(result.maskedText()).as("email: %s", email).contains("[email]");
        }
    }

    @Test
    void flagsNumberWordPhone() {
        PiiRedactor.RedactionResult result = redactor.redact("seven seven one two three four five six seven");
        assertThat(result.matchedPatterns()).contains("PHONE");
        assertThat(result.maskedText()).contains("[phone]");
    }

    // F1/F2 (SEC-024): app/social names flag ONLY with contact-sharing context, and when they do BOTH the app name and
    // the account identifier are masked out of the text.
    @Test
    void flagsSocialAndAppHandlesInContext() {
        PiiRedactor.RedactionResult telegram = redactor.redact("Telegram @kamalfix");
        assertThat(telegram.matchedPatterns()).contains("WHATSAPP");
        assertThat(telegram.maskedText()).contains("[app]").doesNotContain("@kamalfix");

        PiiRedactor.RedactionResult ig = redactor.redact("Add me on IG kamal.repairs");
        assertThat(ig.matchedPatterns()).contains("WHATSAPP");
        assertThat(ig.maskedText()).contains("[app]").doesNotContain("kamal.repairs");

        PiiRedactor.RedactionResult fbHandle = redactor.redact("on facebook kamal.fix");
        assertThat(fbHandle.matchedPatterns()).contains("WHATSAPP");
        assertThat(fbHandle.maskedText()).contains("[app]").doesNotContain("kamal.fix");

        PiiRedactor.RedactionResult myApp = redactor.redact("my telegram is kamalfix");
        assertThat(myApp.matchedPatterns()).contains("WHATSAPP");
        assertThat(myApp.maskedText()).contains("[app]").doesNotContain("kamalfix");

        // Contact verb + app with no identifier still flags and masks the app name.
        assertThat(redactor.redact("find me on facebook").maskedText()).contains("[app]");
        assertThat(redactor.redact("message me on tiktok").matchedPatterns()).contains("WHATSAPP");
    }

    // F2 (re-review): a PLAIN alphanumeric username after an explicit contact verb is also an identifier and must be
    // masked out of the text sent to the scorer.
    @Test
    void masksPlainUsernameAfterContactVerb() {
        for (String text : new String[] {
                "Add me on IG testuser123",
                "message me on telegram kamalfix",
                "dm me on tiktok john_doe99",
                "reach me on facebook kamal.repairs"}) {
            PiiRedactor.RedactionResult result = redactor.redact(text);
            assertThat(result.matchedPatterns()).as(text).contains("WHATSAPP");
            assertThat(result.maskedText()).as(text).contains("[app] [handle]");
        }
        // The specific raw identifiers must be gone from the masked text.
        assertThat(redactor.redact("Add me on IG testuser123").maskedText()).doesNotContain("testuser123");
        assertThat(redactor.redact("message me on telegram kamalfix").maskedText()).doesNotContain("kamalfix");
    }

    // F2 (re-review): a plain username after an explicit contact verb must be masked even with a colon/dash separator.
    @Test
    void masksPlainUsernameWithSeparator() {
        for (String text : new String[] {
                "Add me on IG: testuser123",
                "Add me on IG:testuser123",
                "message me on telegram - kamalfix",
                "contact me on tiktok @john_doe99"}) {
            PiiRedactor.RedactionResult result = redactor.redact(text);
            assertThat(result.matchedPatterns()).as(text).contains("WHATSAPP");
            assertThat(result.maskedText()).as(text).contains("[app]").contains("[handle]");
        }
        assertThat(redactor.redact("Add me on IG: testuser123").maskedText()).doesNotContain("testuser123");
        assertThat(redactor.redact("Add me on IG:testuser123").maskedText()).doesNotContain("testuser123");
        assertThat(redactor.redact("message me on telegram - kamalfix").maskedText()).doesNotContain("kamalfix");
    }

    // A common trailing word after a contact verb + app is NOT an identifier: it stays in the text, only the app is masked.
    @Test
    void doesNotMaskNeutralTrailingWordAsUsername() {
        PiiRedactor.RedactionResult result = redactor.redact("message me on whatsapp please");
        assertThat(result.matchedPatterns()).contains("WHATSAPP");
        assertThat(result.maskedText()).contains("[app]").contains("please").doesNotContain("[handle]");
    }

    // F1: a bare app name with no contact-sharing context must stay SAFE — no signal, no [app] token, text unchanged.
    @Test
    void doesNotFlagBareAppNames() {
        for (String neutral : new String[] {
                "The Facebook app is not working",
                "The technician fixed my Instagram login",
                "I saw your reviews on TikTok",
                "WhatsApp keeps crashing on my phone"}) {
            PiiRedactor.RedactionResult result = redactor.redact(neutral);
            assertThat(result.matchedPatterns()).as("neutral: %s", neutral).isEmpty();
            assertThat(result.maskedText()).as("neutral: %s", neutral).isEqualTo(neutral).doesNotContain("[app]");
        }
    }

    @Test
    void doesNotMatchAppHandlesInsideOtherWords() {
        // "ig"/"fb" must not match inside words like "big" or "figure".
        assertThat(redactor.redact("that is a big figure for the job").matchedPatterns()).isEmpty();
    }

    @Test
    void flagsOffPlatformPaymentPhrases() {
        assertThat(redactor.redact("just transfer the money to my bank").matchedPatterns())
                .contains("TRANSFER_OFF_PLATFORM");
        assertThat(redactor.redact("don't use the app, text me").matchedPatterns()).contains("AVOID_APP");
        assertThat(redactor.redact("you can pay me directly").matchedPatterns()).contains("PAY_DIRECTLY");
        assertThat(redactor.redact("give me the money after the job").matchedPatterns()).contains("PAY_DIRECTLY");
    }
}
