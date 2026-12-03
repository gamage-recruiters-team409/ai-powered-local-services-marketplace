package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;

/**
 * Calculates paid booking cancellation refunds according to BR-006.
 * Does not execute refunds or modify booking and financial state.
 */
@Component
public class CancellationRefundCalculator {

    private static final Duration FULL_REFUND_WINDOW =
            Duration.ofHours(24);

    private static final Duration PARTIAL_REFUND_WINDOW =
            Duration.ofHours(6);

    public CancellationRefundDecision calculate(
            BigDecimal capturedAmount,
            BookingParty cancelledBy,
            Instant cancelledAt,
            Instant slotStart) {

        return calculate(
                capturedAmount,
                cancelledBy,
                cancelledAt,
                slotStart,
                FULL_REFUND_WINDOW.toHours(),
                PARTIAL_REFUND_WINDOW.toHours(),
                50);
    }

    /**
     * Calculates refunds using the policy captured at cancellation time.
     */
    public CancellationRefundDecision calculate(
            BigDecimal capturedAmount,
            BookingParty cancelledBy,
            Instant cancelledAt,
            Instant slotStart,
            long fullRefundBeforeHours,
            long partialRefundBeforeHours,
            int partialRefundPercent) {

        if (partialRefundBeforeHours < 0
                || fullRefundBeforeHours < partialRefundBeforeHours
                || partialRefundPercent < 0
                || partialRefundPercent > 100) {

            throw new IllegalArgumentException(
                    "Invalid cancellation refund policy");
        }

        Duration fullRefundWindow =
                Duration.ofHours(fullRefundBeforeHours);

        Duration partialRefundWindow =
                Duration.ofHours(partialRefundBeforeHours);

        Objects.requireNonNull(cancelledBy, "Cancellation party is required");
        Objects.requireNonNull(cancelledAt, "Cancellation time is required");
        Objects.requireNonNull(slotStart, "Booking start time is required");

        if (capturedAmount == null
                || capturedAmount.signum() <= 0
                || capturedAmount.scale() > 2) {
            throw new IllegalArgumentException(
                    "Invalid captured payment amount");
        }

        Duration notice = Duration.between(cancelledAt, slotStart);

        int refundPercent = switch (cancelledBy) {
            case PROVIDER -> 100;
            case CUSTOMER -> {
                if (notice.compareTo(fullRefundWindow) >= 0) {
                    yield 100;
                }

                if (notice.compareTo(partialRefundWindow) >= 0) {
                    yield partialRefundPercent;
                }

                yield 0;
            }
            default -> throw new IllegalArgumentException(
                    "Unsupported cancellation party");
        };

        BigDecimal refundAmount = capturedAmount
                .multiply(BigDecimal.valueOf(refundPercent))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        return new CancellationRefundDecision(
                refundPercent,
                refundAmount,
                cancelledBy == BookingParty.PROVIDER);
    }

    public record CancellationRefundDecision(
            int refundPercent,
            BigDecimal refundAmount,
            boolean providerPenaltyTrackingRequired) {
    }
}
