package com.gamagerecruiters.marketplace.modules.payment.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class CustomerPaymentActivationGuardTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(CustomerPaymentActivationGuard.class);

    private ApplicationContextRunner sandboxRunner() {
        return contextRunner.withPropertyValues(
                "app.payment.sandbox-qa.enabled=true",
                "app.payment.stripe.enabled=true",
                "app.payment.stripe.secret-key=sk_test_example",
                "app.payment.stripe.webhook-secret=whsec_example");
    }

    private ApplicationContextRunner enabledRunner() {
        return sandboxRunner().withPropertyValues(
                "app.payment.customer-checkout.enabled=true",
                "app.payment.booking-confirmation.enabled=true");
    }

    private void assertBlocked(ApplicationContextRunner runner) {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining(
                            "Customer payment workflow activation is blocked");
        });
    }

    @Test
    void defaultConfigurationAllowsStartup() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(CustomerPaymentActivationGuard.class);
        });
    }

    @Test
    void explicitlyDisabledFlagsAllowStartup() {
        contextRunner.withPropertyValues(
                "app.payment.customer-checkout.enabled=false",
                "app.payment.booking-confirmation.enabled=false")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void enabledCustomerCheckoutRejectsStartup() {
        assertBlocked(sandboxRunner().withPropertyValues(
                "app.payment.customer-checkout.enabled=true"));
    }

    @Test
    void enabledBookingConfirmationRejectsStartup() {
        assertBlocked(sandboxRunner().withPropertyValues(
                "app.payment.booking-confirmation.enabled=true"));
    }

    @Test
    void bothEnabledWithoutSandboxOptInRejectStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.sandbox-qa.enabled=false"));
    }

    @Test
    void explicitlyEnabledSandboxAllowsStartup() {
        enabledRunner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(CustomerPaymentActivationGuard.class);
        });
    }

    @Test
    void disabledStripeRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.enabled=false"));
    }

    @Test
    void liveStripeKeyRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.secret-key=sk_live_example"));
    }

    @Test
    void missingStripeKeyRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.secret-key="));
    }

    @Test
    void missingWebhookSecretRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.webhook-secret="));
    }

    @Test
    void incompleteStripeKeyRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.secret-key=sk_test_"));
    }

    @Test
    void incompleteWebhookSecretRejectsStartup() {
        assertBlocked(enabledRunner().withPropertyValues(
                "app.payment.stripe.webhook-secret=whsec_"));
    }
}
