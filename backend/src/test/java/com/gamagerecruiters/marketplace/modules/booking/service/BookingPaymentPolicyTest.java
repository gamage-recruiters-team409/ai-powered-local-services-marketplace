package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TL-approved payment rule: 24h to start paying after acceptance, + 15 min verification grace, capped by the start. */
class BookingPaymentPolicyTest {

    private static final Instant ACCEPTED = Instant.parse("2026-12-01T04:00:00Z");
    private final BookingPaymentPolicy policy = new BookingPaymentPolicy(1440, 15);

    @Test
    @DisplayName("Job more than 24h away → due exactly 24h after acceptance")
    void dueAfter24Hours() {
        assertThat(policy.paymentDueAt(ACCEPTED, ACCEPTED.plus(Duration.ofDays(5))))
                .isEqualTo(ACCEPTED.plus(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("Job sooner than 24h + grace → due 15 min before the start, so the grace ends at the start")
    void cappedBeforeStart() {
        Instant start = ACCEPTED.plus(Duration.ofHours(6));

        Instant due = policy.paymentDueAt(ACCEPTED, start);

        assertThat(due).isEqualTo(start.minus(Duration.ofMinutes(15)));
        // Even a payment still in its verification grace is settled by the start time.
        assertThat(due.plus(Duration.ofMinutes(15))).isEqualTo(start);
    }

    @Test
    @DisplayName("Boundary: start exactly 24h15m away → both rules give the same deadline")
    void boundary() {
        Instant start = ACCEPTED.plus(Duration.ofHours(24)).plus(Duration.ofMinutes(15));

        assertThat(policy.paymentDueAt(ACCEPTED, start)).isEqualTo(ACCEPTED.plus(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("Timed out only after due + grace (strictly), the same rule for the expiry job and WP07")
    void timeoutAfterGrace() {
        Instant due = ACCEPTED.plus(Duration.ofHours(24));

        assertThat(policy.isPaymentTimedOut(due, due.plus(Duration.ofMinutes(15)))).isFalse();
        assertThat(policy.isPaymentTimedOut(due, due.plus(Duration.ofMinutes(15)).plusSeconds(1))).isTrue();
        assertThat(policy.isPaymentTimedOut(null, due.plus(Duration.ofDays(1)))).isFalse();
    }

    @Test
    @DisplayName("Default configuration is 24 hours / 15 minutes")
    void defaults() throws Exception {
        var ctor = BookingPaymentPolicy.class.getConstructor(long.class, long.class);
        var window = ctor.getParameters()[0].getAnnotation(org.springframework.beans.factory.annotation.Value.class);
        var grace = ctor.getParameters()[1].getAnnotation(org.springframework.beans.factory.annotation.Value.class);

        assertThat(window.value()).isEqualTo("${booking.payment.window-minutes:1440}");
        assertThat(grace.value()).isEqualTo("${booking.payment.expiry-grace-minutes:15}");
    }

    @Test
    @DisplayName("Invalid configuration is rejected at startup")
    void invalidConfig() {
        assertThatThrownBy(() -> new BookingPaymentPolicy(0, 15)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BookingPaymentPolicy(1440, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
