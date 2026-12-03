package com.gamagerecruiters.marketplace.modules.payment.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Map;

import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PayoutPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(PayoutProperties.class);

    @Test
    void springInjectsDefaultMinimumWhenPropertyIsAbsent() {
        contextRunner.run(context -> {
            org.assertj.core.api.Assertions.assertThat(context)
                    .hasNotFailed()
                    .hasSingleBean(PayoutProperties.class);

            assertEquals(new BigDecimal("5000.00"),
                    context.getBean(PayoutProperties.class)
                            .getMinimumAmount());
        });
    }

    @Test
    void springInjectsConfiguredMinimum() {
        contextRunner
                .withPropertyValues(
                        "app.payment.payout.minimum-amount=7500.50")
                .run(context -> {
                    org.assertj.core.api.Assertions.assertThat(context)
                            .hasNotFailed()
                            .hasSingleBean(PayoutProperties.class);

                    assertEquals(new BigDecimal("7500.50"),
                            context.getBean(PayoutProperties.class)
                                    .getMinimumAmount());
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0", "-100.00", "5000.001",
            "1000000000000.00", "invalid"
    })
    void springRejectsInvalidMinimumConfiguration(String amount) {
        contextRunner
                .withPropertyValues(
                        "app.payment.payout.minimum-amount=" + amount)
                .run(context ->
                        org.assertj.core.api.Assertions.assertThat(context)
                                .hasFailed());
    }

    private ApplicationContextRunner deploymentContextRunner(
            Map<String, Object> environmentVariables) {

        return contextRunner
                .withInitializer(context ->
                        context.getEnvironment()
                                .getPropertySources()
                                .addFirst(new SystemEnvironmentPropertySource(
                                        "payoutTestEnvironment",
                                        environmentVariables)))
                .withInitializer(
                        new ConfigDataApplicationContextInitializer());
    }

    @Test
    void deploymentConfigurationUsesDefaultMinimum() {
        deploymentContextRunner(Map.of())
                .run(context -> {
                    org.assertj.core.api.Assertions.assertThat(context)
                            .hasNotFailed();

                    assertEquals(new BigDecimal("5000.00"),
                            context.getBean(PayoutProperties.class)
                                    .getMinimumAmount());
                });
    }

    @Test
    void deploymentConfigurationUsesEnvironmentMinimum() {
        deploymentContextRunner(
                Map.of("PAYOUT_MINIMUM_AMOUNT", "7500.50"))
                .run(context -> {
                    org.assertj.core.api.Assertions.assertThat(context)
                            .hasNotFailed();

                    assertEquals(new BigDecimal("7500.50"),
                            context.getBean(PayoutProperties.class)
                                    .getMinimumAmount());
                });
    }

    @Test
    void deploymentConfigurationRejectsInvalidEnvironmentMinimum() {
        deploymentContextRunner(
                Map.of("PAYOUT_MINIMUM_AMOUNT", "0"))
                .run(context ->
                        org.assertj.core.api.Assertions.assertThat(context)
                                .hasFailed());
    }

    @Test
    void acceptsDefaultThresholdAmount() {
        PayoutProperties properties = new PayoutProperties(new BigDecimal("5000.00"));

        assertEquals(
                new BigDecimal("5000.00"),
                properties.getMinimumAmount());
    }

    @Test
    void acceptsCustomThresholdAmount() {
        PayoutProperties properties = new PayoutProperties(new BigDecimal("7500.50"));

        assertEquals(
                new BigDecimal("7500.50"),
                properties.getMinimumAmount());
    }

    @Test
    void normalizesWholeAmountToTwoDecimalPlaces() {
        PayoutProperties properties = new PayoutProperties(new BigDecimal("2500"));

        assertEquals(
                new BigDecimal("2500.00"),
                properties.getMinimumAmount());
    }

    @Test
    void acceptsSmallestPositiveThreshold() {
        PayoutProperties properties = new PayoutProperties(new BigDecimal("0.01"));

        assertEquals(
                new BigDecimal("0.01"),
                properties.getMinimumAmount());
    }

    @Test
    void acceptsMaximumSupportedThreshold() {
        PayoutProperties properties = new PayoutProperties(
                new BigDecimal("999999999999.99"));

        assertEquals(
                new BigDecimal("999999999999.99"),
                properties.getMinimumAmount());
    }

    @Test
    void rejectsNullThreshold() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PayoutProperties(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0",
            "0.00",
            "-0.01",
            "-5000.00",
            "0.001",
            "5000.001",
            "1000000000000.00"
    })
    void rejectsInvalidThreshold(String amount) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PayoutProperties(
                        new BigDecimal(amount)));
    }
}