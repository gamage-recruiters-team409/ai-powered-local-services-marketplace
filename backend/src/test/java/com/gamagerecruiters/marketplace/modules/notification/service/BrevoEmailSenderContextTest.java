package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

class BrevoEmailSenderContextTest {

    @Test
    void brevoProviderStartsWithOneBrevoEmailSender() {
        runnerWithRequiredProperties()
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EmailSender.class);
                    assertThat(context).hasSingleBean(BrevoEmailSender.class);
                    assertThat(context.getBean(EmailSender.class)).isInstanceOf(BrevoEmailSender.class);
                });
    }

    @Test
    void blankApiKeyFailsWithoutExposingItsValue() {
        runnerWithRequiredProperties()
                .withPropertyValues("app.email.brevo.api-key= ")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure().getCause())
                            .hasMessage("Missing required property: app.email.brevo.api-key");
                });
    }

    @Test
    void nonBrevoProviderDoesNotCreateBrevoEmailSender() {
        new ApplicationContextRunner()
                .withUserConfiguration(BrevoEmailSender.class, EmailTemplateBuilder.class, RestClientConfiguration.class)
                .withPropertyValues("app.email.provider=dev")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(BrevoEmailSender.class);
                });
    }

    private ApplicationContextRunner runnerWithRequiredProperties() {
        return new ApplicationContextRunner()
                .withUserConfiguration(BrevoEmailSender.class, EmailTemplateBuilder.class, RestClientConfiguration.class)
                .withPropertyValues(
                        "app.email.provider=brevo",
                        "app.email.brevo.api-key=dummy-api-key",
                        "app.email.from-address=sender@example.com",
                        "app.email.from-name=Marketplace",
                        "app.frontend.base-url=https://app.example");
    }

    @Configuration(proxyBeanMethods = false)
    static class RestClientConfiguration {

        @Bean
        RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }
    }
}
