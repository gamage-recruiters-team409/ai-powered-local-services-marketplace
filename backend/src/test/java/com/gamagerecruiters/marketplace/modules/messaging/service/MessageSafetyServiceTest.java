package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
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
