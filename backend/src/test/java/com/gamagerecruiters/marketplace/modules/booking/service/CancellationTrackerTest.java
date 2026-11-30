package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;

/** Counting rule and the customer restriction rule (pure logic; the MongoDB query is tested with real MongoDB). */
class CancellationTrackerTest {

    private static final Instant NOW = Instant.parse("2026-11-30T06:00:00Z");
    private final CancellationPolicy policy = new CancellationPolicy(30, 3, 5, 7, 1);

    private static Instant daysAgo(double days) {
        return NOW.minus(Duration.ofMinutes((long) (days * 24 * 60)));
    }

    @ParameterizedTest(name = "{0} → {1} by the canceller counts: {2}")
    @CsvSource({
            "PENDING_PROVIDER, CANCELLED_BY_CUSTOMER, true",
            "AWAITING_PAYMENT, CANCELLED_BY_CUSTOMER, true",
            "CONFIRMED, CANCELLED_BY_CUSTOMER, true",
            "AWAITING_PAYMENT, CANCELLED_BY_PROVIDER, false",
            "CONFIRMED, CANCELLED_BY_PROVIDER, true",
            "IN_PROGRESS, CANCELLED_BY_PROVIDER, true",
            "PENDING_PROVIDER, DECLINED, false",
            "AWAITING_PAYMENT, EXPIRED, false"
    })
    @DisplayName("Counting rule: customer withdrawals and cancellations count; provider only after payment")
    void countingRule(BookingStatus from, BookingStatus to, boolean expected) {
        assertThat(CancellationTracker.counts(new BookingStatusChange(from, to, NOW, "u", null))).isEqualTo(expected);
    }

    @Test
    @DisplayName("wouldCount matches the counting rule before the cancellation happens")
    void wouldCount() {
        assertThat(CancellationTracker.wouldCount(BookingParty.CUSTOMER, BookingStatus.PENDING_PROVIDER)).isTrue();
        assertThat(CancellationTracker.wouldCount(BookingParty.PROVIDER, BookingStatus.AWAITING_PAYMENT)).isFalse();
        assertThat(CancellationTracker.wouldCount(BookingParty.PROVIDER, BookingStatus.CONFIRMED)).isTrue();
    }

    @Test
    @DisplayName("5th cancellation 2 days ago (all within 30 days) → restricted until 7 days after it")
    void restrictedSevenDaysAfterFifth() {
        List<Instant> times = List.of(daysAgo(20), daysAgo(10), daysAgo(6), daysAgo(4), daysAgo(2));

        assertThat(CancellationTracker.restrictedUntil(times, policy, NOW)).contains(daysAgo(2).plus(Duration.ofDays(7)));
    }

    @Test
    @DisplayName("Restriction over: the 5th cancellation was more than 7 days ago")
    void restrictionEnded() {
        List<Instant> times = List.of(daysAgo(25), daysAgo(20), daysAgo(15), daysAgo(12), daysAgo(8));

        assertThat(CancellationTracker.restrictedUntil(times, policy, NOW)).isEmpty();
    }

    @Test
    @DisplayName("Only 4 cancellations → not restricted")
    void fourIsNotEnough() {
        assertThat(CancellationTracker.restrictedUntil(List.of(daysAgo(4), daysAgo(3), daysAgo(2), daysAgo(1)),
                policy, NOW)).isEmpty();
    }

    @Test
    @DisplayName("5 cancellations spread over more than 30 days never reached the threshold → not restricted")
    void spreadOutIsNotEnough() {
        List<Instant> times = List.of(daysAgo(36), daysAgo(20), daysAgo(10), daysAgo(5), daysAgo(1));

        assertThat(CancellationTracker.restrictedUntil(times, policy, NOW)).isEmpty();
    }

    @Test
    @DisplayName("A 6th cancellation extends the restriction to 7 days after the latest one")
    void sixthExtends() {
        List<Instant> times = List.of(daysAgo(9), daysAgo(8), daysAgo(7), daysAgo(6), daysAgo(5), daysAgo(1));

        assertThat(CancellationTracker.restrictedUntil(times, policy, NOW)).contains(daysAgo(1).plus(Duration.ofDays(7)));
    }

    @Test
    @DisplayName("Invalid settings are rejected at startup")
    void invalidPolicy() {
        assertThatThrownBy(() -> new CancellationPolicy(0, 3, 5, 7, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CancellationPolicy(30, 6, 5, 7, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CancellationPolicy(30, 3, 5, -1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CancellationPolicy(30, 3, 5, 7, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
