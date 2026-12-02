package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageSafetyService.SpamCheckResult;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageSafetyService.SpamVerdict;

class MessageSafetyServiceTest {

    private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void allowsMessagesUnderRateLimitAndRejectsOverLimitWith429AndRetryHint() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 20, 60L, 1000, true, clock);

        for (int i = 0; i < 20; i++) {
            safety.checkRateLimit("user-1");
        }

        assertThatThrownBy(() -> safety.checkRateLimit("user-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException apiEx = (ApiException) error;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MESSAGE_RATE_LIMITED");
                    assertThat(apiEx.getMessage()).contains("retry after 60 seconds");
                });
    }

    @Test
    void slidingWindowResetsAfterWindowElapses() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 2, 60L, 1000, true, clock);

        safety.checkRateLimit("user-1");
        clock.advanceSeconds(30);
        safety.checkRateLimit("user-1");

        assertThatThrownBy(() -> safety.checkRateLimit("user-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getMessage()).contains("retry after 30 seconds"));

        clock.advanceSeconds(31);
        safety.checkRateLimit("user-1");
    }

    @Test
    void rateLimitsAreIndependentPerUser() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 1, 60L, 1000, true, clock);

        safety.checkRateLimit("user-a");
        assertThatThrownBy(() -> safety.checkRateLimit("user-a")).isInstanceOf(ApiException.class);

        safety.checkRateLimit("user-b");
    }

    @Test
    void purgeExpiredRemovesIdleUsersToBoundMemory() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 5, 60L, 100, true, clock);

        safety.checkRateLimit("user-1");
        safety.checkRateLimit("user-2");
        assertThat(safety.trackedUserCount()).isEqualTo(2);

        clock.advanceSeconds(601);
        safety.purgeExpired(clock.instant());

        assertThat(safety.trackedUserCount()).isZero();
    }

    @Test
    void rejectsClearSpamViolations() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 50, 60L, 1000, true, clock);

        SpamCheckResult tooLong = safety.checkAndRecordSpam("user-1", "a ".repeat(1001));
        assertThat(tooLong.verdict()).isEqualTo(SpamVerdict.REJECT);
        assertThat(tooLong.errorCode()).isEqualTo("MESSAGE_SPAM_TOO_LONG");

        SpamCheckResult tooManyLinks = safety.checkAndRecordSpam("user-1",
                "https://a.com https://b.com https://c.com https://d.com https://e.com");
        assertThat(tooManyLinks.verdict()).isEqualTo(SpamVerdict.REJECT);
        assertThat(tooManyLinks.errorCode()).isEqualTo("MESSAGE_SPAM_EXCESSIVE_LINKS");

        SpamCheckResult repeatedChars = safety.checkAndRecordSpam("user-1", "Hellooooooooooooooo");
        assertThat(repeatedChars.verdict()).isEqualTo(SpamVerdict.REJECT);
        assertThat(repeatedChars.errorCode()).isEqualTo("MESSAGE_SPAM_REPEATED_CHARS");

        assertThat(safety.checkAndRecordSpam("user-1", "Same message").verdict()).isEqualTo(SpamVerdict.ALLOW);
        assertThat(safety.checkAndRecordSpam("user-1", "Same message").verdict()).isEqualTo(SpamVerdict.ALLOW);
        assertThat(safety.checkAndRecordSpam("user-1", "Same message").verdict()).isEqualTo(SpamVerdict.FLAG_BORDERLINE);
        SpamCheckResult fourthRepeat = safety.checkAndRecordSpam("user-1", "Same message");
        assertThat(fourthRepeat.verdict()).isEqualTo(SpamVerdict.REJECT);
        assertThat(fourthRepeat.errorCode()).isEqualTo("MESSAGE_SPAM_REPEATED");

        // Sending a different message resets the consecutive identical streak.
        assertThat(safety.checkAndRecordSpam("user-1", "Different message").verdict()).isEqualTo(SpamVerdict.ALLOW);
    }

    @Test
    void flagsBorderlineSpamRulesAndDoesNotFlagNormalEmailAddressAsUrls() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 50, 60L, 1000, true, clock);

        assertThat(safety.checkAndRecordSpam("user-1", "Reach me at alice@example.com").verdict())
                .isEqualTo(SpamVerdict.ALLOW);
        assertThat(safety.checkAndRecordSpam("user-1", "https://a.com https://b.com https://c.com").verdict())
                .isEqualTo(SpamVerdict.FLAG_BORDERLINE);
        assertThat(safety.checkAndRecordSpam("user-1", "Whaaaaaaaat").verdict())
                .isEqualTo(SpamVerdict.FLAG_BORDERLINE);
        assertThat(safety.checkAndRecordSpam("user-1", "word ".repeat(310)).verdict())
                .isEqualTo(SpamVerdict.FLAG_BORDERLINE);
    }

    @Test
    void storesContentFingerprintsInsteadOfReadableBodies() {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 20, 60L, 1000, true, clock);

        safety.checkAndRecordSpam("user-1", "Call 0771234567");
        safety.checkAndRecordSpam("user-1", "  call   0771234567 ");

        List<String> stored = safety.recentFingerprintsForUser("user-1");
        assertThat(stored).hasSize(2);
        assertThat(stored.get(0)).hasSize(64).isEqualTo(stored.get(1));
        assertThat(stored.get(0)).doesNotContain("0771234567").doesNotContain("call");
    }

    @Test
    void concurrentRequestsForSameUserStrictlyEnforceRateLimit() throws Exception {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 5, 60L, 1000, true, clock);

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rateLimited = new AtomicInteger();
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        safety.checkRateLimit("same-user");
                        allowed.incrementAndGet();
                    } catch (ApiException ex) {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                        rateLimited.incrementAndGet();
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> task : tasks) {
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(allowed.get()).isEqualTo(5);
        assertThat(rateLimited.get()).isEqualTo(11);
    }

    @Test
    void concurrentNewUserRegistrationsNeverExceedConfiguredCapacity() throws Exception {
        MutableClock clock = new MutableClock(START);
        int capacity = 4;
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 10, 60L, capacity, true, clock);

        int threads = 24;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger registered = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String userId = "new-user-" + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        safety.checkRateLimit(userId);
                        registered.incrementAndGet();
                    } catch (ApiException ex) {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                        rejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(registered.get()).isEqualTo(capacity);
        assertThat(rejected.get()).isEqualTo(threads - capacity);
        assertThat(safety.trackedUserCount()).isEqualTo(capacity);
        assertThat(safety.reservedSlotCount()).isEqualTo(capacity);
    }

    @Test
    void sameUserRequestsAtMaxCapacityAreAdmittedOnceFirstSlotExists() throws Exception {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 10, 60L, 1, true, clock);

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger admitted = new AtomicInteger();
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    safety.checkRateLimit("shared-user");
                    admitted.incrementAndGet();
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(admitted.get()).isEqualTo(threads);
        assertThat(safety.trackedUserCount()).isEqualTo(1);
        assertThat(safety.reservedSlotCount()).isEqualTo(1);
    }

    @Test
    void concurrentPurgeAndActiveSendNeverLoseTrackingState() throws Exception {
        MutableClock clock = new MutableClock(START);
        MessageSafetyService safety = MessageSafetyService.createForTest(true, 5, 60L, 1000, true, clock);

        // Seed an idle user whose retention has expired so purgeExpired actively evicts entries.
        safety.checkRateLimit("stale-user");
        clock.advanceSeconds(601);

        int sendThreads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(sendThreads + 2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < sendThreads; i++) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    safety.checkRateLimit("active-user");
                    allowed.incrementAndGet();
                    return null;
                }));
            }
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    for (int iter = 0; iter < 50; iter++) {
                        safety.purgeExpired(clock.instant());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(allowed.get()).isEqualTo(5);
        // Active user must still retain all 5 timestamps so the 6th send is rate-limited.
        assertThatThrownBy(() -> safety.checkRateLimit("active-user"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MESSAGE_RATE_LIMITED"));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        private void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
