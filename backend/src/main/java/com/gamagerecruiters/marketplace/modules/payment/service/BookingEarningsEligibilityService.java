package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.DisputePayoutHold;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;

/**
 * Determines booking-level earnings eligibility for payout allocation
 * and provider penalty recovery.
 *
 * Financial integrity violations fail closed, while ordinary ineligible
 * bookings return a zero eligible balance.
 */
@Service
public class BookingEarningsEligibilityService {

    private final BookingFinancialSnapshotService snapshotService;
    private final BookingFacade bookingFacade;
    private final CompletionLookup completionLookup;
    private final DisputePayoutHoldRepository holdRepository;
    private final BookingPayoutAllocationCalculator allocationCalculator;
    private final BookingCancellationEligibilityService cancellationEligibilityService;

    public BookingEarningsEligibilityService(
            BookingFinancialSnapshotService snapshotService,
            BookingFacade bookingFacade,
            CompletionLookup completionLookup,
            DisputePayoutHoldRepository holdRepository,
            BookingPayoutAllocationCalculator allocationCalculator,
            BookingCancellationEligibilityService cancellationEligibilityService) {

        this.snapshotService = Objects.requireNonNull(snapshotService);
        this.bookingFacade = Objects.requireNonNull(bookingFacade);
        this.completionLookup = Objects.requireNonNull(completionLookup);
        this.holdRepository = Objects.requireNonNull(holdRepository);
        this.allocationCalculator = Objects.requireNonNull(allocationCalculator);
        this.cancellationEligibilityService =
                Objects.requireNonNull(cancellationEligibilityService);
    }

    /**
     * Returns the available earnings that satisfy the existing
     * completed-booking financial eligibility rules.
     */
    public BigDecimal calculateEligibleAvailable(
            String providerId,
            String currency,
            String bookingId,
            String paymentId,
            List<EarningsLedgerEntry> entries,
            Instant now,
            Duration maturityDuration) {

        requireText(providerId, "Provider ID");
        requireText(currency, "Currency");
        requireText(bookingId, "Booking ID");
        requireText(paymentId, "Payment ID");

        Objects.requireNonNull(entries, "Ledger entries are required");
        Objects.requireNonNull(now, "Current time is required");
        Objects.requireNonNull(
                maturityDuration, "Maturity duration is required");

        if (maturityDuration.isNegative()) {
            throw new IllegalArgumentException(
                    "Maturity duration must not be negative");
        }

        for (EarningsLedgerEntry entry : entries) {
            if (entry == null
                    || !providerId.equals(entry.getProviderId())
                    || !currency.equals(entry.getCurrency())
                    || !bookingId.equals(entry.getBookingId())
                    || !paymentId.equals(entry.getPaymentId())) {

                throw new IllegalStateException(
                        "Earnings eligibility ledger identity mismatch");
            }

            entry.validate();
        }

        if (entries.isEmpty()) {
            return BigDecimal.ZERO;
        }

        BookingFinancialSnapshotService.FinancialSnapshot snapshot = snapshotService.getSnapshot(bookingId);

        if (snapshot == null
                || !bookingId.equals(snapshot.bookingId())
                || !providerId.equals(snapshot.providerId())
                || !currency.equals(snapshot.currency())
                || !paymentId.equals(snapshot.paymentId())) {

            throw new IllegalStateException(
                    "Payout allocation ownership mismatch");
        }

        if (snapshot.paymentStatus() == null
                || snapshot.refundedAmount() == null
                || snapshot.refundedAmount().signum() < 0) {

            throw new IllegalStateException(
                    "Invalid payout allocation financial snapshot");
        }

        if (snapshot.activeFinancialReservation()) {
            return BigDecimal.ZERO;
        }

        if (snapshot.paymentStatus() != PaymentStatus.CAPTURED
                && snapshot.paymentStatus() != PaymentStatus.RELEASED
                && snapshot.paymentStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
            return BigDecimal.ZERO;
        }

        var participants = bookingFacade.getBookingParticipants(bookingId);

        if (participants == null
                || !bookingId.equals(participants.bookingId())
                || !providerId.equals(participants.providerId())) {

            throw new IllegalStateException(
                    "Payout allocation booking ownership mismatch");
        }

        if (participants.status() == null) {
            throw new IllegalStateException(
                    "Payout allocation booking status is missing");
        }

        if (participants.status() == BookingStatus.CANCELLED_BY_CUSTOMER) {

            if (snapshot.customerId() == null
                    || !snapshot.customerId().equals(
                            participants.customerId())) {

                throw new IllegalStateException(
                        "Cancellation customer identity mismatch");
            }

            var eligibility = cancellationEligibilityService.evaluate(
                    bookingId,
                    paymentId,
                    snapshot.customerId(),
                    providerId,
                    currency,
                    snapshot.paymentStatus(),
                    snapshot.capturedAmount(),
                    snapshot.commissionAmount(),
                    snapshot.refundedAmount(),
                    now);

            if (eligibility.isEmpty()
                    || !eligibility.get().isMatured(now)
                    || hasActiveDisputeHold(bookingId)) {

                return BigDecimal.ZERO;
            }

            BigDecimal available =
                    allocationCalculator.calculateAvailable(entries);

            if (available == null
                    || available.signum() < 0
                    || available.compareTo(
                            eligibility.get().providerEntitlement()) > 0) {

                throw new IllegalStateException(
                        "Invalid cancellation available earnings balance");
            }

            return available;
        }

        if (participants.status() != BookingStatus.COMPLETED
                || snapshot.paymentStatus() == PaymentStatus.PARTIALLY_REFUNDED
                || snapshot.refundedAmount().signum() > 0) {

            return BigDecimal.ZERO;
        }

        var confirmedAt = completionLookup.findConfirmedAt(bookingId);

        if (confirmedAt == null) {
            throw new IllegalStateException(
                    "Completion lookup result is unavailable");
        }

        if (confirmedAt.isEmpty()) {
            return BigDecimal.ZERO;
        }

        Instant confirmationTime = confirmedAt.get();

        if (confirmationTime.isAfter(now)) {
            throw new IllegalStateException(
                    "Payout blocked: completion confirmation is in the future for booking "
                            + bookingId);
        }

        if (now.isBefore(confirmationTime.plus(maturityDuration))) {
            return BigDecimal.ZERO;
        }

        if (hasActiveDisputeHold(bookingId)) {
            return BigDecimal.ZERO;
        }

        BigDecimal available = allocationCalculator.calculateAvailable(entries);

        if (available == null || available.signum() < 0) {
            throw new IllegalStateException(
                    "Invalid available earnings balance");
        }

        return available;
    }

    private boolean hasActiveDisputeHold(String bookingId) {

        List<DisputePayoutHold> holds = holdRepository.findByBookingId(bookingId);

        if (holds == null) {
            throw new IllegalStateException(
                    "Dispute hold history is unavailable");
        }

        for (DisputePayoutHold hold : holds) {

            if (hold == null || hold.getStatus() == null) {
                throw new IllegalStateException(
                        "Dispute hold history contains invalid data");
            }

            if (hold.getStatus() == DisputePayoutHold.HoldStatus.PENDING
                    || hold.getStatus() == DisputePayoutHold.HoldStatus.APPLIED
                    || "SETTLING".equals(hold.getStatus().name())) {
                return true;
            }
        }

        return false;
    }

    private static void requireText(String value, String field) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}