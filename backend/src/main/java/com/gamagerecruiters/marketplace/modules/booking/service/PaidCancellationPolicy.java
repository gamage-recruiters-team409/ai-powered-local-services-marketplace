package com.gamagerecruiters.marketplace.modules.booking.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.IntSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationPolicySnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;

/**
 * Money rules of a paid cancellation (BR-006, C-01, TL-approved penalty), worked out once when the booking is
 * cancelled and stored on it as {@link CancellationFinancialSnapshot} for WP07 (agreed 01/12/2026):
 * <ul>
 *   <li>Basis = the booking's own {@code priceSnapshot.totalPrice} (per visit for recurring bookings), before
 *       commission.</li>
 *   <li>Customer: 24 h or more before the start → 100 % refund; 6 – 24 h → 50 %; less than 6 h (also after the
 *       start) → 0 %. No penalty.</li>
 *   <li>Provider: the customer gets 100 % back; penalty = {@code provider_penalty_pct} (WP09 platform setting,
 *       default 30) % of the basis.</li>
 *   <li>Amounts have 2 decimals, HALF_UP – the same rules as WP07's CancellationRefundCalculator.</li>
 * </ul>
 */
@Component
public class PaidCancellationPolicy {

    static final int FULL_REFUND_BEFORE_HOURS = 24;
    static final int PARTIAL_REFUND_BEFORE_HOURS = 6;
    static final int PARTIAL_REFUND_PERCENT = 50;
    static final String PENALTY_SETTING = "provider_penalty_pct";
    static final int DEFAULT_PENALTY_PERCENT = 30;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

    private final IntSupplier penaltyPercent;

    @Autowired
    public PaidCancellationPolicy(PlatformSettingsService platformSettings) {
        this(() -> platformSettings.getInt(PENALTY_SETTING, DEFAULT_PENALTY_PERCENT));
    }

    PaidCancellationPolicy(IntSupplier penaltyPercent) {
        this.penaltyPercent = penaltyPercent;
    }

    /** The snapshot for {@code party} cancelling this paid booking at {@code now}; settlement status PENDING. */
    public CancellationFinancialSnapshot calculate(Booking booking, BookingParty party, Instant now) {
        BigDecimal basis = basisOf(booking);
        int penaltyPct = currentPenaltyPercent();
        CancellationPolicySnapshot policy = new CancellationPolicySnapshot(FULL_REFUND_BEFORE_HOURS,
                PARTIAL_REFUND_BEFORE_HOURS, PARTIAL_REFUND_PERCENT, penaltyPct);

        Duration notice = Duration.between(now, booking.getSlotStart());
        int refundPercent = party == BookingParty.PROVIDER ? 100 : customerRefundPercent(notice);
        int appliedPenalty = party == BookingParty.PROVIDER ? penaltyPct : 0;

        return new CancellationFinancialSnapshot(party, now, hours(notice), basis, currencyOf(booking),
                refundPercent, percentOf(basis, refundPercent), appliedPenalty, percentOf(basis, appliedPenalty),
                policy, CancellationSettlementStatus.PENDING, null);
    }

    /**
     * Identifies the money terms of cancelling this booking: who cancels, currency, basis, refund and penalty
     * (percent and amount). The same terms always give the same id; any difference gives another one. Used only to
     * check that the confirmed preview still applies – the amounts are always the server's own.
     */
    public static String termsId(String bookingId, CancellationFinancialSnapshot terms) {
        String canonical = String.join("|", bookingId, terms.cancelledBy().name(), terms.currency(),
                terms.basisAmount().toPlainString(), Integer.toString(terms.refundPercent()),
                terms.refundAmount().toPlainString(), Integer.toString(terms.penaltyPercent()),
                terms.penaltyAmount().toPlainString());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** BR-006 for the customer: the notice is measured from the cancellation to the slot start. */
    static int customerRefundPercent(Duration notice) {
        if (notice.compareTo(Duration.ofHours(FULL_REFUND_BEFORE_HOURS)) >= 0) {
            return 100;
        }
        if (notice.compareTo(Duration.ofHours(PARTIAL_REFUND_BEFORE_HOURS)) >= 0) {
            return PARTIAL_REFUND_PERCENT;
        }
        return 0;
    }

    static BigDecimal percentOf(BigDecimal basis, int percent) {
        return basis.multiply(BigDecimal.valueOf(percent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    /** Hours between the cancellation and the start, 2 decimals (negative after the start). */
    static BigDecimal hours(Duration notice) {
        return BigDecimal.valueOf(notice.toMinutes()).divide(MINUTES_PER_HOUR, 2, RoundingMode.HALF_UP);
    }

    private int currentPenaltyPercent() {
        int value = penaltyPercent.getAsInt();
        if (value < 0 || value > 100) {
            throw new IllegalStateException("Invalid configured provider penalty percentage");
        }
        return value;
    }

    private static BigDecimal basisOf(Booking booking) {
        if (booking.getPriceSnapshot() == null || booking.getPriceSnapshot().totalPrice() == null
                || booking.getPriceSnapshot().totalPrice().signum() <= 0 || booking.getSlotStart() == null) {
            throw new ResourceConflictException("PRICE_SNAPSHOT_MISSING",
                    "This booking has no price record, so it cannot be cancelled online. Please contact support.");
        }
        return booking.getPriceSnapshot().totalPrice().setScale(2, RoundingMode.HALF_UP);
    }

    private static String currencyOf(Booking booking) {
        String currency = booking.getPriceSnapshot().currency();
        return currency == null || currency.isBlank() ? "LKR" : currency;
    }
}
