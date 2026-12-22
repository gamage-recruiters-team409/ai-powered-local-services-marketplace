package com.gamagerecruiters.marketplace.modules.verification.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

class VerificationUploadReservationRecoveryTest {

    private static final String ENABLED_PROPERTY =
            "app.verification.upload-reservation-recovery.enabled";

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(TestConfiguration.class);

    @Test
    void startsRecoveryWhenEnabled() {
        contextRunner
                .withPropertyValues(ENABLED_PROPERTY + "=true")
                .run(context -> {
                    VerificationUploadReservationRecovery worker =
                            context.getBean(VerificationUploadReservationRecovery.class);

                    worker.startRecovery();

                    verify(context.getBean(VerificationAtomicUpdates.class))
                            .recoverExpiredUploadReservations(any(Instant.class));
                    ScheduledExecutorService executor = recoveryExecutor(worker);
                    assertNotNull(executor);
                    assertFalse(executor.isShutdown());
                });
    }

    @Test
    void doesNotRunOrCreateExecutorWhenDisabled() {
        contextRunner
                .withPropertyValues(ENABLED_PROPERTY + "=false")
                .run(context -> {
                    VerificationUploadReservationRecovery worker =
                            context.getBean(VerificationUploadReservationRecovery.class);

                    worker.startRecovery();

                    verifyNoInteractions(context.getBean(VerificationAtomicUpdates.class));
                    assertNull(recoveryExecutor(worker));
                });
    }

    @Test
    void defaultsToEnabled() {
        contextRunner.run(context -> {
            VerificationUploadReservationRecovery worker =
                    context.getBean(VerificationUploadReservationRecovery.class);

            worker.startRecovery();

            verify(context.getBean(VerificationAtomicUpdates.class))
                    .recoverExpiredUploadReservations(any(Instant.class));
            ScheduledExecutorService executor = recoveryExecutor(worker);
            assertNotNull(executor);
            assertFalse(executor.isShutdown());
        });
    }

    private static ScheduledExecutorService recoveryExecutor(
            VerificationUploadReservationRecovery worker
    ) {
        return (ScheduledExecutorService) ReflectionTestUtils.getField(
                worker,
                "recoveryExecutor"
        );
    }

    @Configuration(proxyBeanMethods = false)
    @Import(VerificationUploadReservationRecovery.class)
    static class TestConfiguration {

        @Bean
        VerificationAtomicUpdates verificationAtomicUpdates() {
            return mock(VerificationAtomicUpdates.class);
        }
    }
}
