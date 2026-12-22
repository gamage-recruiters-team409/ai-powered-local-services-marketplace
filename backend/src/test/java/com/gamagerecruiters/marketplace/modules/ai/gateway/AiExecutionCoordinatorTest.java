package com.gamagerecruiters.marketplace.modules.ai.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AiExecutionCoordinatorTest {

    private AiExecutionCoordinator coordinator;

    @AfterEach
    void tearDown() {
        if (coordinator != null) {
            coordinator.shutdown();
        }
    }

    @Test
    @DisplayName("Rejects saturated concurrent requests immediately and recovers once workers finish")
    void rejectsWhenSaturatedAndRecovers() throws Exception {
        coordinator = new AiExecutionCoordinator(2);
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);

        Thread first = new Thread(() -> coordinator.execute(Duration.ofSeconds(2), () -> {
            entered.countDown();
            await(release);
            return "one";
        }));
        Thread second = new Thread(() -> coordinator.execute(Duration.ofSeconds(2), () -> {
            entered.countDown();
            await(release);
            return "two";
        }));
        first.start();
        second.start();
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();

        long started = System.nanoTime();
        assertThatThrownBy(() -> coordinator.execute(Duration.ofSeconds(2), () -> "third"))
                .isInstanceOf(AiGatewayException.class)
                .satisfies(ex -> assertThat(((AiGatewayException) ex).getErrorCode())
                        .isEqualTo(AiGatewayErrorCode.UNAVAILABLE));
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(elapsedMs).isLessThan(200L);

        release.countDown();
        first.join(2000);
        second.join(2000);

        String recovered = coordinator.execute(Duration.ofSeconds(1), () -> "recovered");
        assertThat(recovered).isEqualTo("recovered");
    }

    @Test
    @DisplayName("Cancels and interrupts slow tasks on timeout and recovers for subsequent calls")
    void cancelsSlowTaskOnTimeoutAndRecovers() throws Exception {
        coordinator = new AiExecutionCoordinator(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        CountDownLatch cleanupDone = new CountDownLatch(1);

        assertThatThrownBy(() -> coordinator.execute(Duration.ofMillis(80), () -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ex) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            } finally {
                cleanupDone.countDown();
            }
            return "late";
        }))
                .isInstanceOf(AiGatewayException.class)
                .satisfies(ex -> assertThat(((AiGatewayException) ex).getErrorCode())
                        .isEqualTo(AiGatewayErrorCode.TIMEOUT));

        assertThat(cleanupDone.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted.get()).isTrue();

        String next = coordinator.execute(Duration.ofSeconds(1), () -> "healthy");
        assertThat(next).isEqualTo("healthy");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
