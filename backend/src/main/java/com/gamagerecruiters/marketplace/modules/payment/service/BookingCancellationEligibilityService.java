package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Validates retained earnings eligibility for settled customer cancellations.
 *
 * Cancellation earnings follow the existing 72-hour maturity policy,
 * measured from successful cancellation settlement completion.
 */
@Service
public class BookingCancellationEligibilityService {

    private static final Duration MATURITY_DURATION = Duration.ofHours(72);

    private static final String SUPPORTED_CURRENCY = "LKR";

    private final BookingCancellationSettlementRepository repository;

    public BookingCancellationEligibilityService(
            BookingCancellationSettlementRepository repository) {

        this.repository = Objects.requireNonNull(repository);
    }

    /**
     * Returns the verified maturity timestamp and remaining provider
     * entitlement for a successfully settled customer cancellation.
     *
     * Ordinary ineligible settlements return an empty result.
     * Financial integrity violations fail closed.
     */
    public Optional<CancellationEligibility> evaluate(
            String bookingId,
            String paymentId,
            String customerId,
            String providerId,
            String currency,
            PaymentStatus paymentStatus,
            BigDecimal capturedAmount,
            BigDecimal commissionAmount,
            BigDecimal refundedAmount,
            Instant now) {

        requireText(bookingId, "Booking ID");
        requireText(paymentId, "Payment ID");
        requireText(customerId, "Customer ID");
        requireText(providerId, "Provider ID");
        requireText(currency, "Currency");

        Objects.requireNonNull(now, "Current time is required");
        Objects.requireNonNull(
                paymentStatus, "Payment status is required");

        requireMoney(capturedAmount, "Captured amount");
        requireMoney(commissionAmount, "Commission amount");
        requireMoney(refundedAmount, "Refunded amount");

        if (capturedAmount.signum() <= 0
                || commissionAmount.compareTo(capturedAmount) > 0
                || refundedAmount.compareTo(capturedAmount) > 0) {

            throw new IllegalStateException(
                    "Invalid cancellation payment amounts");
        }

        if (!SUPPORTED_CURRENCY.equals(currency)) {
            return Optional.empty();
        }

        var result = repository.findById(bookingId);

        if (result.isEmpty()) {
            return Optional.empty();
        }

        var settlement = result.get();

        settlement.validateFinancialSnapshot();

        if (!bookingId.equals(settlement.getBookingId())
                || !paymentId.equals(settlement.getPaymentId())
                || !customerId.equals(settlement.getCustomerId())
                || !providerId.equals(settlement.getProviderId())
                || !currency.equals(settlement.getCurrency())) {

            throw new IllegalStateException(
                    "Cancellation settlement ownership mismatch");
        }

        if (settlement.getStatus() != BookingCancellationSettlementStatus.COMPLETED) {

            return Optional.empty();
        }

        if (settlement.getCancelledBy() != BookingParty.CUSTOMER) {
            return Optional.empty();
        }

        if (settlement.getPenaltyAmount().signum() != 0) {
            throw new IllegalStateException(
                    "Customer cancellation contains a provider penalty");
        }

        if (capturedAmount.compareTo(
                settlement.getCapturedAmount()) != 0
                || commissionAmount.compareTo(
                        settlement.getOriginalCommissionAmount()) != 0) {

            throw new IllegalStateException(
                    "Cancellation payment snapshot mismatch");
        }

        if (refundedAmount.compareTo(
                settlement.getRefundAmount()) != 0) {

            // Additional or unresolved refunds must not unlock earnings.
            return Optional.empty();
        }

        BigDecimal retainedAmount = capturedAmount.subtract(refundedAmount);

        if (retainedAmount.signum() <= 0) {
            return Optional.empty();
        }

        if (refundedAmount.signum() > 0) {

            if (paymentStatus != PaymentStatus.PARTIALLY_REFUNDED) {
                return Optional.empty();
            }

            requireText(
                    settlement.getRefundOperationId(),
                    "Completed refund operation ID");

        } else {

            if (paymentStatus != PaymentStatus.CAPTURED
                    && paymentStatus != PaymentStatus.RELEASED) {

                return Optional.empty();
            }

            if (settlement.getRefundOperationId() != null) {
                throw new IllegalStateException(
                        "Unexpected refund operation for zero-refund cancellation");
            }
        }

        Instant completedAt = settlement.getCompletedAt();

        if (completedAt == null
                || completedAt.isBefore(settlement.getCancelledAt())
                || completedAt.isAfter(now)) {

            throw new IllegalStateException(
                    "Invalid cancellation settlement completion timestamp");
        }

        BigDecimal providerEntitlement = new RefundCommissionCalculator()
                .calculateRemainingProviderEarnings(
                        capturedAmount,
                        commissionAmount,
                        refundedAmount);

        requireMoney(
                providerEntitlement,
                "Remaining provider entitlement");

        if (providerEntitlement.compareTo(retainedAmount) > 0) {

            throw new IllegalStateException(
                    "Provider entitlement exceeds retained payment amount");
        }

        if (providerEntitlement.signum() == 0) {
            return Optional.empty();
        }

        return Optional.of(new CancellationEligibility(
                completedAt.plus(MATURITY_DURATION),
                providerEntitlement));
    }

    private static void requireText(
            String value,
            String fieldName) {

        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())) {

            throw new IllegalArgumentException(
                    fieldName + " must be normalized and non-blank");
        }
    }

    private static void requireMoney(
            BigDecimal value,
            String fieldName) {

        if (value == null
                || value.signum() < 0
                || value.scale() > 2) {

            throw new IllegalArgumentException(
                    fieldName + " must be non-negative with valid precision");
        }
    }

    public record CancellationEligibility(
            Instant eligibleAt,
            BigDecimal providerEntitlement) {

        public boolean isMatured(Instant now) {

            Objects.requireNonNull(now);

            return !now.isBefore(eligibleAt);
        }
    }
}