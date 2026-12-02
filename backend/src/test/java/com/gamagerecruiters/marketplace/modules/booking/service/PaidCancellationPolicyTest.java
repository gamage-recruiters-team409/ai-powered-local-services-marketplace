package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;

/** BR-006 refund windows, provider penalty and rounding of the paid-cancellation snapshot. */
class PaidCancellationPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-02T04:30:00Z");

    private final PaidCancellationPolicy policy = new PaidCancellationPolicy(() -> 30);

    private static Booking booking(String totalPrice, Duration beforeStart) {
        Booking booking = new Booking();
        booking.setId("b-1");
        booking.setSlotStart(NOW.plus(beforeStart));
        booking.setPriceSnapshot(new BookingPriceSnapshot("Cleaning", "cat-1", "FIXED", new BigDecimal(totalPrice),
                List.of(), new BigDecimal(totalPrice), "LKR", new BigDecimal("0.10"), 60, NOW));
        return booking;
    }

    @Test
    @DisplayName("Customer: exactly 24 h → 100%; just under 24 h → 50%; exactly 6 h → 50%; just under 6 h → 0%")
    void customerWindows() {
        assertThat(policy.calculate(booking("6500", Duration.ofHours(24)), BookingParty.CUSTOMER, NOW)
                .refundPercent()).isEqualTo(100);
        assertThat(policy.calculate(booking("6500", Duration.ofHours(24).minusMinutes(1)), BookingParty.CUSTOMER, NOW)
                .refundPercent()).isEqualTo(50);
        assertThat(policy.calculate(booking("6500", Duration.ofHours(6)), BookingParty.CUSTOMER, NOW)
                .refundPercent()).isEqualTo(50);
        assertThat(policy.calculate(booking("6500", Duration.ofHours(6).minusMinutes(1)), BookingParty.CUSTOMER, NOW)
                .refundPercent()).isZero();
        assertThat(policy.calculate(booking("6500", Duration.ofHours(-1)), BookingParty.CUSTOMER, NOW)
                .refundPercent()).isZero();
    }

    @Test
    @DisplayName("Customer snapshot: amounts, no penalty, policy used, PENDING, hours before start")
    void customerSnapshot() {
        CancellationFinancialSnapshot s = policy.calculate(booking("6500", Duration.ofHours(10).plusMinutes(15)),
                BookingParty.CUSTOMER, NOW);

        assertThat(s.cancelledBy()).isEqualTo(BookingParty.CUSTOMER);
        assertThat(s.cancelledAt()).isEqualTo(NOW);
        assertThat(s.basisAmount()).isEqualByComparingTo("6500.00");
        assertThat(s.basisAmount().scale()).isEqualTo(2);
        assertThat(s.currency()).isEqualTo("LKR");
        assertThat(s.refundAmount()).isEqualByComparingTo("3250.00");
        assertThat(s.penaltyPercent()).isZero();
        assertThat(s.penaltyAmount()).isEqualByComparingTo("0.00");
        assertThat(s.hoursBeforeStart()).isEqualByComparingTo("10.25");
        assertThat(s.policy().fullRefundBeforeHours()).isEqualTo(24);
        assertThat(s.policy().partialRefundBeforeHours()).isEqualTo(6);
        assertThat(s.policy().partialRefundPercent()).isEqualTo(50);
        assertThat(s.policy().providerPenaltyPercent()).isEqualTo(30);
        assertThat(s.settlementStatus()).isEqualTo(CancellationSettlementStatus.PENDING);
        assertThat(s.settlementAcceptedAt()).isNull();
    }

    @Test
    @DisplayName("Provider: customer 100% back and the configured penalty on the basis, at any time")
    void providerPenalty() {
        CancellationFinancialSnapshot s = policy.calculate(booking("6500", Duration.ofHours(1)), BookingParty.PROVIDER,
                NOW);

        assertThat(s.refundPercent()).isEqualTo(100);
        assertThat(s.refundAmount()).isEqualByComparingTo("6500.00");
        assertThat(s.penaltyPercent()).isEqualTo(30);
        assertThat(s.penaltyAmount()).isEqualByComparingTo("1950.00");

        PaidCancellationPolicy changed = new PaidCancellationPolicy(() -> 25);
        assertThat(changed.calculate(booking("6500", Duration.ofHours(1)), BookingParty.PROVIDER, NOW)
                .penaltyAmount()).isEqualByComparingTo("1625.00");
    }

    @Test
    @DisplayName("Money is rounded HALF_UP to 2 decimals")
    void rounding() {
        CancellationFinancialSnapshot customer = policy.calculate(booking("1234.55", Duration.ofHours(8)),
                BookingParty.CUSTOMER, NOW);
        assertThat(customer.refundAmount()).isEqualByComparingTo("617.28"); // 617.275 → 617.28

        CancellationFinancialSnapshot provider = policy.calculate(booking("1234.55", Duration.ofHours(8)),
                BookingParty.PROVIDER, NOW);
        assertThat(provider.penaltyAmount()).isEqualByComparingTo("370.37"); // 370.365 → 370.37
    }

    @Test
    @DisplayName("No price record → 409 PRICE_SNAPSHOT_MISSING; an invalid penalty setting is refused")
    void invalidInputs() {
        Booking noPrice = booking("6500", Duration.ofHours(30));
        noPrice.setPriceSnapshot(null);
        assertThatThrownBy(() -> policy.calculate(noPrice, BookingParty.CUSTOMER, NOW))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("PRICE_SNAPSHOT_MISSING"));

        PaidCancellationPolicy broken = new PaidCancellationPolicy(() -> 120);
        assertThatThrownBy(() -> broken.calculate(booking("6500", Duration.ofHours(30)), BookingParty.PROVIDER, NOW))
                .isInstanceOf(IllegalStateException.class);
    }
}
