package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationPolicySnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingCancellationInfo;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPaymentSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.TrustedBookingSystemCall;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

/**
 * Validates paid cancellation settlement requests against trusted
 * booking information and persisted financial snapshots.
 *
 * This service does not execute refunds, modify earnings or persist
 * settlement records.
 */
@Service
public class BookingCancellationValidationService {

    private static final String CURRENCY = "LKR";

    private final BookingFacade bookingFacade;

    private final BookingFinancialSnapshotService financialSnapshotService;

    private final CancellationRefundCalculator refundCalculator;

    public BookingCancellationValidationService(
            BookingFacade bookingFacade,
            BookingFinancialSnapshotService financialSnapshotService,
            CancellationRefundCalculator refundCalculator) {

        this.bookingFacade = Objects.requireNonNull(bookingFacade);

        this.financialSnapshotService = Objects.requireNonNull(financialSnapshotService);

        this.refundCalculator = Objects.requireNonNull(refundCalculator);
    }

    /**
     * Builds a validated initial settlement snapshot.
     *
     * Must be invoked from a trusted background workflow after
     * the booking cancellation has been committed.
     */
    public BookingCancellationSettlement validateNewSettlement(
            String bookingId,
            BigDecimal requestedRefundAmount,
            BigDecimal requestedPenaltyAmount,
            String idempotencyKey) {

        String normalizedBookingId = requireText(bookingId, "Booking ID");

        String normalizedKey = requireText(idempotencyKey, "Idempotency key");

        if (!("cancel-" + normalizedBookingId).equals(normalizedKey)) {
            throw new IllegalArgumentException(
                    "Invalid cancellation idempotency key");
        }

        BigDecimal requestedRefund = requireMoney(
                requestedRefundAmount, "Requested refund amount");

        BigDecimal requestedPenalty = requireMoney(
                requestedPenaltyAmount, "Requested penalty amount");

        return TrustedBookingSystemCall.run(
                TrustedBookingSystemCall.Purpose.PAYMENT_PROCESSING,
                () -> validateTrustedCancellation(
                        normalizedBookingId,
                        requestedRefund,
                        requestedPenalty,
                        normalizedKey));
    }

    private BookingCancellationSettlement validateTrustedCancellation(
            String bookingId,
            BigDecimal requestedRefund,
            BigDecimal requestedPenalty,
            String idempotencyKey) {

        BookingCancellationInfo cancellation = Objects.requireNonNull(
                bookingFacade.getCancellationInfo(bookingId),
                "Cancellation information is required");

        BookingParticipants participants = Objects.requireNonNull(
                bookingFacade.getBookingParticipants(bookingId),
                "Booking participants are required");

        BookingPaymentSnapshot bookingSnapshot = Objects.requireNonNull(
                bookingFacade.getPaymentSnapshot(bookingId),
                "Booking payment snapshot is required");

        validateCancellation(
                bookingId,
                cancellation,
                participants,
                bookingSnapshot);

        BookingFinancialSnapshotService.FinancialSnapshot financial = financialSnapshotService.getSnapshot(bookingId);

        validateFinancialSnapshot(
                bookingId,
                participants,
                bookingSnapshot,
                financial);

        CancellationFinancialSnapshot cancellationSnapshot =
                cancellation.financialSnapshot();

        CancellationPolicySnapshot policy = validateCancellationSnapshot(
                cancellation, participants, financial, cancellationSnapshot);

        CancellationRefundCalculator.CancellationRefundDecision decision =
                refundCalculator.calculate(
                        cancellationSnapshot.basisAmount().setScale(2),
                        cancellation.cancelledBy(),
                        cancellation.cancelledAt(),
                        participants.slotStart(),
                        policy.fullRefundBeforeHours(),
                        policy.partialRefundBeforeHours(),
                        policy.partialRefundPercent());

        int penaltyPercent = decision.providerPenaltyTrackingRequired()
                ? policy.providerPenaltyPercent()
                : 0;

        BigDecimal penaltyAmount = financial.capturedAmount()
                .multiply(BigDecimal.valueOf(penaltyPercent))
                .divide(
                        BigDecimal.valueOf(100),
                        2,
                        RoundingMode.HALF_UP);

        if (cancellationSnapshot.refundPercent() != decision.refundPercent()
                || cancellationSnapshot.penaltyPercent() != penaltyPercent
                || requireMoney(cancellationSnapshot.refundAmount(),
                        "Snapshot refund amount").compareTo(decision.refundAmount()) != 0
                || requireMoney(cancellationSnapshot.penaltyAmount(),
                        "Snapshot penalty amount").compareTo(penaltyAmount) != 0) {

            throw new IllegalStateException(
                    "Cancellation snapshot amounts do not match captured policy");
        }

        if (requestedRefund.compareTo(decision.refundAmount()) != 0) {
            throw new IllegalArgumentException(
                    "Requested refund does not match trusted cancellation policy");
        }

        if (requestedPenalty.compareTo(penaltyAmount) != 0) {
            throw new IllegalArgumentException(
                    "Requested penalty does not match trusted penalty policy");
        }

        return new BookingCancellationSettlement(
                bookingId,
                idempotencyKey,
                financial.paymentId(),
                financial.customerId(),
                financial.providerId(),
                financial.currency(),
                cancellation.cancelledBy(),
                cancellation.cancelledAt(),
                financial.capturedAmount(),
                financial.commissionAmount(),
                decision.refundPercent(),
                decision.refundAmount(),
                penaltyPercent,
                penaltyAmount,
                Instant.now());
    }

    private void validateCancellation(
            String bookingId,
            BookingCancellationInfo cancellation,
            BookingParticipants participants,
            BookingPaymentSnapshot snapshot) {

        if (!bookingId.equals(cancellation.bookingId())
                || !bookingId.equals(participants.bookingId())
                || !bookingId.equals(snapshot.bookingId())) {

            throw new IllegalStateException(
                    "Cancellation booking identity mismatch");
        }

        if (!cancellation.cancelled()
                || !cancellation.everConfirmed()
                || cancellation.unpaidCancellation()) {

            throw new IllegalStateException(
                    "Settlement requires a paid cancelled booking");
        }

        if (cancellation.cancelledFrom() != BookingStatus.CONFIRMED
                && cancellation.cancelledFrom() != BookingStatus.IN_PROGRESS) {

            throw new IllegalStateException(
                    "Unsupported previous booking status");
        }

        BookingStatus expectedStatus;

        if (cancellation.cancelledBy() == BookingParty.CUSTOMER) {

            expectedStatus = BookingStatus.CANCELLED_BY_CUSTOMER;

        } else if (cancellation.cancelledBy() == BookingParty.PROVIDER) {

            expectedStatus = BookingStatus.CANCELLED_BY_PROVIDER;

        } else {

            throw new IllegalStateException(
                    "Unsupported cancellation party");
        }

        if (cancellation.status() != expectedStatus
                || participants.status() != expectedStatus
                || snapshot.status() != expectedStatus) {

            throw new IllegalStateException(
                    "Inconsistent booking cancellation status");
        }

        if (cancellation.cancelledAt() == null
                || participants.slotStart() == null
                || cancellation.cancelledAt().isAfter(Instant.now())) {

            throw new IllegalStateException(
                    "Invalid booking cancellation timestamps");
        }
    }

    private void validateFinancialSnapshot(
            String bookingId,
            BookingParticipants participants,
            BookingPaymentSnapshot bookingSnapshot,
            BookingFinancialSnapshotService.FinancialSnapshot financial) {

        Objects.requireNonNull(
                financial, "Financial snapshot is required");

        if (!bookingId.equals(financial.bookingId())
                || !Objects.equals(
                        participants.customerId(),
                        financial.customerId())
                || !Objects.equals(
                        participants.providerId(),
                        financial.providerId())
                || !Objects.equals(
                        bookingSnapshot.customerId(),
                        financial.customerId())
                || !Objects.equals(
                        bookingSnapshot.providerId(),
                        financial.providerId())) {

            throw new IllegalStateException(
                    "Cancellation financial ownership mismatch");
        }

        if (!CURRENCY.equals(financial.currency())
                || !CURRENCY.equals(bookingSnapshot.currency())) {

            throw new IllegalStateException(
                    "Unsupported cancellation settlement currency");
        }

        // Initial settlement must not overlap an existing refund
        // or previously released payment.
        if (financial.paymentStatus() != PaymentStatus.CAPTURED
                || financial.refundedAmount() == null
                || financial.refundedAmount().signum() != 0) {

            throw new IllegalStateException(
                    "Initial cancellation requires an unrefunded captured payment");
        }

        BigDecimal capturedAmount = requireMoney(
                financial.capturedAmount(), "Captured amount");

        BigDecimal bookingAmount = requireMoney(
                bookingSnapshot.amount(), "Booking amount");

        BigDecimal commission = requireMoney(
                financial.commissionAmount(), "Commission amount");

        if (capturedAmount.signum() <= 0
                || capturedAmount.compareTo(bookingAmount) != 0
                || commission.compareTo(capturedAmount) > 0) {

            throw new IllegalStateException(
                    "Invalid cancellation financial snapshot");
        }
    }

    /**
     * Validates the immutable WP05 snapshot against trusted booking
     * and payment facts without reading current platform settings.
     */
    private CancellationPolicySnapshot validateCancellationSnapshot(
            BookingCancellationInfo cancellation,
            BookingParticipants participants,
            BookingFinancialSnapshotService.FinancialSnapshot financial,
            CancellationFinancialSnapshot snapshot) {

        if (snapshot == null || snapshot.policy() == null) {
            throw new IllegalStateException(
                    "Paid cancellation financial snapshot is required");
        }

        if (snapshot.cancelledBy() != cancellation.cancelledBy()
                || !Objects.equals(snapshot.cancelledAt(), cancellation.cancelledAt())
                || !Objects.equals(snapshot.currency(), financial.currency())) {

            throw new IllegalStateException(
                    "Cancellation snapshot identity mismatch");
        }

        if (snapshot.settlementStatus() != CancellationSettlementStatus.PENDING
                || snapshot.settlementAcceptedAt() != null) {

            throw new IllegalStateException(
                    "New cancellation settlement requires a pending snapshot");
        }

        BigDecimal basis = requireMoney(
                snapshot.basisAmount(), "Cancellation basis amount");

        if (basis.signum() <= 0
                || basis.compareTo(financial.capturedAmount()) != 0) {

            throw new IllegalStateException(
                    "Cancellation basis does not match captured payment");
        }

        Duration notice = Duration.between(
                cancellation.cancelledAt(), participants.slotStart());

        BigDecimal expectedHours = BigDecimal.valueOf(notice.toMinutes())
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);

        if (snapshot.hoursBeforeStart() == null
                || snapshot.hoursBeforeStart().compareTo(expectedHours) != 0) {

            throw new IllegalStateException(
                    "Cancellation snapshot notice period mismatch");
        }

        CancellationPolicySnapshot policy = snapshot.policy();

        if (policy.partialRefundBeforeHours() < 0
                || policy.fullRefundBeforeHours() < policy.partialRefundBeforeHours()
                || policy.partialRefundPercent() < 0
                || policy.partialRefundPercent() > 100
                || policy.providerPenaltyPercent() < 0
                || policy.providerPenaltyPercent() > 100) {

            throw new IllegalStateException(
                    "Invalid captured cancellation policy");
        }

        return policy;
    }

    private static String requireText(String value, String field) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    field + " is required");
        }

        return value.trim();
    }

    private static BigDecimal requireMoney(
            BigDecimal value,
            String field) {

        if (value == null
                || value.signum() < 0
                || value.stripTrailingZeros().scale() > 2) {

            throw new IllegalArgumentException(
                    field + " is invalid");
        }

        return value.setScale(2);
    }
}