package com.gamagerecruiters.marketplace.modules.messaging.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduled conversation retention cleanup outside the "test" profile.
 */
@Configuration
@EnableScheduling
@Profile("!test")
@ConditionalOnProperty(
        name = "app.messaging.retention.cleanup-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class MessagingRetentionSchedulingConfig {
}
