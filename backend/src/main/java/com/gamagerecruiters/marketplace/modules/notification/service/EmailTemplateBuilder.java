package com.gamagerecruiters.marketplace.modules.notification.service;

import java.math.BigDecimal;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class EmailTemplateBuilder {
    public record EmailTemplate(String textContent, String htmlContent) { }

    public EmailTemplate build(EmailType type, Map<String, Object> data, String frontendBaseUrl) {
        String normalizedBaseUrl = normalizeBaseUrl(frontendBaseUrl);
        String name = escape(String.valueOf(data.get("name")));
        String title = type == EmailType.NOTIFICATION ? escape(String.valueOf(data.get("title"))) : subject(type, data);
        String message = type == EmailType.NOTIFICATION ? escape(String.valueOf(data.get("message"))) : defaultMessage(type, data);
        String target = type == EmailType.NOTIFICATION ? normalizedBaseUrl : link(type, data);
        if (!isSafeTarget(target, normalizedBaseUrl)) throw new IllegalArgumentException("Invalid email link");
        String escapedTarget = escape(target);
        String label = buttonLabel(type);
        String expiry = expirySentence(type, data);
        String ignore = type == EmailType.NOTIFICATION ? "" : "If you did not request this, you can safely ignore this email.";
        String text = "LocalServe\n\n" + title + "\n\nHello " + name + ",\n" + message
                + optionalTextPart(expiry) + "\n\n" + label + ": " + target + optionalTextPart(ignore)
                + "\n\nAI-Powered Local Services Marketplace";
        String html = "<html><body style=\"margin:0;background:#f3f4f6\"><div style=\"max-width:560px;margin:0 auto;font-family:Arial,sans-serif;color:#1f2937;background:#ffffff\"><div style=\"background:#0F766E;color:#ffffff;padding:18px 24px;font-weight:bold\">LocalServe</div><div style=\"padding:24px\"><h2>" + title
                + "</h2><p>Hello " + name + ",</p><p>" + message + "</p>" + optionalHtmlPart(expiry)
                + "<p><a style=\"background:#0F766E;color:#fff;padding:12px 18px;text-decoration:none;border-radius:4px\" href=\""
                + escapedTarget + "\">" + label + "</a></p>" + optionalHtmlPart(ignore)
                + "<p style=\"font-size:12px\">AI-Powered Local Services Marketplace</p></div></div></body></html>";
        return new EmailTemplate(text, html);
    }
    private String subject(EmailType type, Map<String, Object> data) { return type == EmailType.ACCOUNT_VERIFICATION ? "Verify your email" : "Reset your password"; }
    private String defaultMessage(EmailType type, Map<String, Object> data) { return type == EmailType.ACCOUNT_VERIFICATION ? "Please verify your email address to activate your account." : "We received a request to reset your password. Use the button below to choose a new password."; }
    private String buttonLabel(EmailType type) { return switch (type) { case ACCOUNT_VERIFICATION -> "Verify email"; case PASSWORD_RESET -> "Reset password"; case NOTIFICATION -> "Open LocalServe"; }; }
    private String expirySentence(EmailType type, Map<String, Object> data) {
        if (type == EmailType.NOTIFICATION) return "";
        Long minutes = positiveMinutes(data.get("expiresInMinutes"));
        if (minutes == null) return "";
        String duration = minutes % 60 == 0 ? (minutes / 60) + (minutes == 60 ? " hour" : " hours")
                : minutes + (minutes == 1 ? " minute" : " minutes");
        return "This link expires in " + duration + ".";
    }
    private Long positiveMinutes(Object value) {
        try {
            if (value instanceof Number number) {
                BigDecimal minutes = new BigDecimal(number.toString());
                if (minutes.signum() <= 0 || minutes.stripTrailingZeros().scale() > 0) return null;
                return minutes.longValueExact();
            }
            if (value instanceof String text && text.matches("\\d+")) {
                long minutes = Long.parseLong(text);
                return minutes > 0 ? minutes : null;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Invalid expiry data simply omits the optional expiry sentence.
        }
        return null;
    }
    private String optionalTextPart(String value) { return value.isEmpty() ? "" : "\n\n" + value; }
    private String optionalHtmlPart(String value) { return value.isEmpty() ? "" : "<p>" + escape(value) + "</p>"; }
    private String link(EmailType type, Map<String, Object> data) { return String.valueOf(data.get(type == EmailType.ACCOUNT_VERIFICATION ? "verificationLink" : "resetLink")); }
    private String escape(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }
    private String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) throw new IllegalArgumentException("Invalid frontend base URL");
        String normalized = baseUrl.trim();
        if (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        if (normalized.isBlank() || !(normalized.startsWith("http://") || normalized.startsWith("https://"))) {
            throw new IllegalArgumentException("Invalid frontend base URL");
        }
        return normalized;
    }
    private boolean isSafeTarget(String target, String normalizedBaseUrl) {
        if (target == null || target.indexOf('\\') >= 0) return false;
        for (int index = 0; index < target.length(); index++) if (Character.isWhitespace(target.charAt(index)) || Character.isISOControl(target.charAt(index))) return false;
        if (target.equals(normalizedBaseUrl)) return true;
        if (!target.startsWith(normalizedBaseUrl) || target.length() == normalizedBaseUrl.length()) return false;
        char separator = target.charAt(normalizedBaseUrl.length());
        return separator == '/' || separator == '?' || separator == '#';
    }
}
