package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

class EmailTemplateBuilderTest {

    private final EmailTemplateBuilder builder = new EmailTemplateBuilder();

    @Test
    void escapesScriptAndQuotesInNotificationValues() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "<script>name</script>", "title", "\"title\"", "message", "<script>message</script>"),
                "https://app.example");

        assertThat(template.htmlContent()).contains("&lt;script&gt;name&lt;/script&gt;", "&quot;title&quot;",
                "&lt;script&gt;message&lt;/script&gt;");
    }

    @Test
    void notificationButtonAlwaysUsesFrontendBaseUrl() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "Person", "title", "Title", "message", "Message", "link", "https://bad.example"),
                "https://app.example");

        assertThat(template.htmlContent()).contains("href=\"https://app.example\"")
                .doesNotContain("https://bad.example");
    }

    @Test
    void notificationButtonUsesNormalizedBaseUrl() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "Person", "title", "Title", "message", "Message"),
                "https://app.example/");

        assertThat(template.htmlContent()).contains("href=\"https://app.example\"");
    }

    @Test
    void acceptsOnlyLinksWithinTheExactFrontendBasePath() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "http://localhost:5173/verify?token=abc",
                        "expiresInMinutes", 10),
                "http://localhost:5173/");

        assertThat(template.htmlContent()).contains("http://localhost:5173/verify?token=abc");
    }

    @Test
    void rejectsUnsafeOrLookAlikeVerificationLinks() {
        for (String link : new String[]{"http://localhost:5173.evil.com/x", "http://localhost:5173@evil.com",
                "https://evil.com", "javascript:alert(1)", "http://localhost:5173/verify link"}) {
            assertThatThrownBy(() -> builder.build(EmailType.ACCOUNT_VERIFICATION,
                    Map.of("name", "Person", "verificationLink", link, "expiresInMinutes", 10),
                    "http://localhost:5173"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsEveryLinkWhenFrontendBaseUrlIsBlank() {
        assertThatThrownBy(() -> builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "http://localhost:5173/verify", "expiresInMinutes", 10),
                " "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void label1Verify() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 10),
                "https://app.example");

        assertThat(template.htmlContent()).contains("Verify email").doesNotContain("Open marketplace");
        assertThat(template.textContent()).contains("Verify email").doesNotContain("Open marketplace");
    }

    @Test
    void label2Reset() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.PASSWORD_RESET,
                Map.of("name", "Person", "resetLink", "https://app.example/reset", "expiresInMinutes", 10),
                "https://app.example");

        assertThat(template.htmlContent()).contains("Reset password").doesNotContain("Open marketplace");
        assertThat(template.textContent()).contains("Reset password").doesNotContain("Open marketplace");
    }

    @Test
    void label3Notif() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "Person", "title", "Title", "message", "Message"), "https://app.example");

        assertThat(template.htmlContent()).contains("Open LocalServe").doesNotContain("Open marketplace");
        assertThat(template.textContent()).contains("Open LocalServe").doesNotContain("Open marketplace");
    }

    @Test
    void expiry1Day() {
        EmailTemplateBuilder.EmailTemplate day = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 1440),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate hour = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 60),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate minute = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 1),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate stringMinutes = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", "30"),
                "https://app.example");

        assertThat(day.textContent()).contains("This link expires in 24 hours.");
        assertThat(hour.textContent()).contains("This link expires in 1 hour.");
        assertThat(minute.textContent()).contains("This link expires in 1 minute.");
        assertThat(stringMinutes.textContent()).contains("This link expires in 30 minutes.");
    }

    @Test
    void expiry2Min() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.PASSWORD_RESET,
                Map.of("name", "Person", "resetLink", "https://app.example/reset", "expiresInMinutes", 30),
                "https://app.example");

        assertThat(template.htmlContent()).contains("This link expires in 30 minutes.");
        assertThat(template.textContent()).contains("This link expires in 30 minutes.");
    }

    @Test
    void expiry3None() {
        EmailTemplateBuilder.EmailTemplate missing = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify"), "https://app.example");
        EmailTemplateBuilder.EmailTemplate zero = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 0),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate negative = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", -1),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate invalid = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", "abc"),
                "https://app.example");

        assertThat(missing.textContent()).doesNotContain("expires in", "null");
        assertThat(zero.textContent()).doesNotContain("expires in", "null");
        assertThat(negative.textContent()).doesNotContain("expires in", "null");
        assertThat(invalid.textContent()).doesNotContain("expires in", "null");
    }

    @Test
    void ignore1Yes() {
        EmailTemplateBuilder.EmailTemplate verification = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "Person", "verificationLink", "https://app.example/verify", "expiresInMinutes", 10),
                "https://app.example");
        EmailTemplateBuilder.EmailTemplate reset = builder.build(EmailType.PASSWORD_RESET,
                Map.of("name", "Person", "resetLink", "https://app.example/reset", "expiresInMinutes", 10),
                "https://app.example");

        assertThat(verification.htmlContent()).contains("If you did not request this, you can safely ignore this email.");
        assertThat(reset.htmlContent()).contains("If you did not request this, you can safely ignore this email.");
    }

    @Test
    void ignore2No() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "Person", "title", "Title", "message", "Message"), "https://app.example");

        assertThat(template.htmlContent()).doesNotContain("If you did not request this, you can safely ignore this email.");
        assertThat(template.textContent()).doesNotContain("If you did not request this, you can safely ignore this email.");
    }

    @Test
    void brand1Head() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.NOTIFICATION,
                Map.of("name", "Person", "title", "Title", "message", "Message"), "https://app.example");

        assertThat(template.htmlContent()).contains("#0F766E", "LocalServe");
    }

    @Test
    void text1Parts() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.PASSWORD_RESET,
                Map.of("name", "Person", "resetLink", "https://app.example/reset?token=abc", "expiresInMinutes", 30),
                "https://app.example");

        assertThat(template.textContent()).contains("Reset password", "https://app.example/reset?token=abc",
                "If you did not request this, you can safely ignore this email.");
    }

    @Test
    void esc1Name() {
        EmailTemplateBuilder.EmailTemplate template = builder.build(EmailType.ACCOUNT_VERIFICATION,
                Map.of("name", "<b>x</b>", "verificationLink", "https://app.example/verify", "expiresInMinutes", 10),
                "https://app.example");

        assertThat(template.htmlContent()).contains("Hello &lt;b&gt;x&lt;/b&gt;,").doesNotContain("Hello <b>x</b>,");
    }
}
