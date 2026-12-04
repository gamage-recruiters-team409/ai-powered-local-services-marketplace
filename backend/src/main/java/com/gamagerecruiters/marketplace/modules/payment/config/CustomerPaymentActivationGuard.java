package com.gamagerecruiters.marketplace.modules.payment.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Keeps customer payment activation fail-closed while allowing explicitly
 * enabled Stripe sandbox integration testing.
 */
@Component
public final class CustomerPaymentActivationGuard {

    public CustomerPaymentActivationGuard(
            @Value("${app.payment.customer-checkout.enabled:false}")
            boolean customerCheckoutEnabled,
            @Value("${app.payment.booking-confirmation.enabled:false}")
            boolean bookingConfirmationEnabled,
            @Value("${app.payment.sandbox-qa.enabled:false}")
            boolean sandboxQaEnabled,
            @Value("${app.payment.stripe.enabled:false}")
            boolean stripeEnabled,
            @Value("${app.payment.stripe.secret-key:}")
            String stripeSecretKey,
            @Value("${app.payment.stripe.webhook-secret:}")
            String webhookSecret) {

        if (!customerCheckoutEnabled && !bookingConfirmationEnabled) {
            return;
        }

        if (!customerCheckoutEnabled
                || !bookingConfirmationEnabled
                || !sandboxQaEnabled
                || !stripeEnabled
                || stripeSecretKey == null
                || !stripeSecretKey.trim().startsWith("sk_test_")
                || stripeSecretKey.trim().length() <= "sk_test_".length()
                || webhookSecret == null
                || !webhookSecret.trim().startsWith("whsec_")
                || webhookSecret.trim().length() <= "whsec_".length()) {
            throw new IllegalStateException(
                    "Customer payment workflow activation is blocked "
                            + "outside explicitly enabled Stripe sandbox QA");
        }
    }
}
