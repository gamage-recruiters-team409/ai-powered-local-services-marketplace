
package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;

/**
 * Calculates provider earnings balances from financial ledger events.
 *
 * <p>
 * Each event transfers or deducts a monetary amount according to
 * its type. Invalid event sequences that would create a negative
 * balance are rejected.
 * </p>
 *
 * <p>
 * This calculator performs no database writes and does not
 * authorize financial operations.
 * </p>
 */
@Component
public class EarningsBalanceCalculator {

    /**
     * Immutable snapshot of calculated provider earnings.
     */
    public record EarningsBalance(
            BigDecimal pending,
            BigDecimal available,
            BigDecimal held,
            BigDecimal paidOut,
            BigDecimal payoutReserved,
            BigDecimal refundReserved,
            BigDecimal outstandingPenalty) {

        /**
         * Preserves compatibility with existing six-balance callers.
         */
        public EarningsBalance(
                BigDecimal pending,
                BigDecimal available,
                BigDecimal held,
                BigDecimal paidOut,
                BigDecimal payoutReserved,
                BigDecimal refundReserved) {

            this(pending, available, held, paidOut,
                    payoutReserved, refundReserved, BigDecimal.ZERO);
        }

        /**
         * Preserves compatibility with existing five-balance callers.
         */
        public EarningsBalance(
                BigDecimal pending,
                BigDecimal available,
                BigDecimal held,
                BigDecimal paidOut,
                BigDecimal payoutReserved) {

            this(pending, available, held, paidOut,
                    payoutReserved, BigDecimal.ZERO);
        }

        /**
         * Preserves compatibility with existing four-balance callers.
         */
        public EarningsBalance(
                BigDecimal pending,
                BigDecimal available,
                BigDecimal held,
                BigDecimal paidOut) {
            this(pending, available, held, paidOut, BigDecimal.ZERO, BigDecimal.ZERO);
        }
    }

    /**
     * Calculates balances from a single provider's ledger events.
     *
     * @param entries financial events belonging to one provider
     * @return calculated earnings balance snapshot
     */
    public EarningsBalance calculate(List<EarningsLedgerEntry> entries) {
        return calculateInternal(entries, true);
    }

    /**
     * Calculates payment-specific balances without replaying provider-wide
     * penalty liabilities across unrelated payments.
     */
    public EarningsBalance calculateForPayment(
            List<EarningsLedgerEntry> entries) {

        Objects.requireNonNull(entries, "Ledger entries are required");

        String paymentId = null;
        String bookingId = null;

        for (EarningsLedgerEntry entry : entries) {
            Objects.requireNonNull(entry, "Ledger entry must not be null");
            entry.validate();

            if (paymentId == null) {
                paymentId = entry.getPaymentId();
                bookingId = entry.getBookingId();
            } else if (!paymentId.equals(entry.getPaymentId())
                    || !bookingId.equals(entry.getBookingId())) {
                throw new IllegalArgumentException(
                        "Ledger entries must belong to one booking/payment pair");
            }
        }

        return calculateInternal(entries, false);
    }

    private EarningsBalance calculateInternal(
            List<EarningsLedgerEntry> entries,
            boolean includePenaltyLiability) {

        Objects.requireNonNull(entries, "Ledger entries are required");

        // Validate all entries before calculating financial balances.
        // Persisted events must have an assigned processing sequence.
        List<EarningsLedgerEntry> ordered = entries.stream()
                .map(entry -> Objects.requireNonNull(
                        entry, "Ledger entry must not be null"))
                .peek(EarningsLedgerEntry::validate)
                .peek(entry -> {
                    if (entry.getSequenceNumber() == null) {
                        throw new IllegalStateException(
                                "Ledger event is missing its processing sequence: "
                                        + entry.getEventKey());
                    }
                })
                .sorted(Comparator.comparingLong(
                        EarningsLedgerEntry::getSequenceNumber))
                .toList();

        // A sequence must uniquely identify an event's position within
        // the provider/currency ledger. Never guess the processing order.
        for (int i = 1; i < ordered.size(); i++) {
            long previousSequence = ordered.get(i - 1).getSequenceNumber();
            long currentSequence = ordered.get(i).getSequenceNumber();

            if (previousSequence == currentSequence) {
                throw new IllegalStateException(
                        "Duplicate earnings ledger processing sequence: "
                                + currentSequence);
            }
        }

        BigDecimal pending = BigDecimal.ZERO;
        BigDecimal available = BigDecimal.ZERO;
        BigDecimal held = BigDecimal.ZERO;
        BigDecimal paidOut = BigDecimal.ZERO;
        BigDecimal payoutReserved = BigDecimal.ZERO;
        BigDecimal refundReserved = BigDecimal.ZERO;
        BigDecimal outstandingPenalty = BigDecimal.ZERO;

        String providerId = null;
        String currency = null;

        for (EarningsLedgerEntry entry : ordered) {
            entry.validate();

            // Never combine events belonging to different providers.
            if (providerId == null) {
                providerId = entry.getProviderId();
            } else if (!providerId.equals(entry.getProviderId())) {
                throw new IllegalArgumentException(
                        "Ledger entries must belong to one provider");
            }

            // Prevent accidental aggregation across currencies.
            if (currency == null) {
                currency = entry.getCurrency();
            } else if (!currency.equals(entry.getCurrency())) {
                throw new IllegalArgumentException(
                        "Ledger entries must use the same currency");
            }

            BigDecimal amount = entry.getAmount();
            EarningsLedgerEventType type = entry.getEventType();

            switch (type) {
                case EARNING_PENDING -> pending = pending.add(amount);

                case EARNING_AVAILABLE -> {
                    pending = pending.subtract(amount);
                    available = available.add(amount);
                }

                case EARNING_HOLD_FROM_PENDING -> {
                    pending = pending.subtract(amount);
                    held = held.add(amount);
                }

                case EARNING_HOLD -> {
                    available = available.subtract(amount);
                    held = held.add(amount);
                }

                case EARNING_RELEASE -> {
                    held = held.subtract(amount);
                    available = available.add(amount);
                }
                case EARNING_RELEASE_TO_PENDING -> {
                    held = held.subtract(amount);
                    pending = pending.add(amount);
                }

                case PAYOUT_DEBIT -> {
                    if (includePenaltyLiability && outstandingPenalty.signum() > 0) {
                        throw new IllegalStateException(
                                "Outstanding provider penalties must be recovered before payout");
                    }
                    available = available.subtract(amount);
                    paidOut = paidOut.add(amount);
                }

                case PAYOUT_RESERVE -> {
                    if (includePenaltyLiability && outstandingPenalty.signum() > 0) {
                        throw new IllegalStateException(
                                "Outstanding provider penalties must be recovered before payout");
                    }
                    available = available.subtract(amount);
                    payoutReserved = payoutReserved.add(amount);
                }

                case PAYOUT_RELEASE -> {
                    payoutReserved = payoutReserved.subtract(amount);
                    available = available.add(amount);
                }

                case PAYOUT_SETTLE -> {
                    payoutReserved = payoutReserved.subtract(amount);
                    paidOut = paidOut.add(amount);
                }

                case REFUND_FROM_PENDING ->
                    pending = pending.subtract(amount);

                case REFUND_FROM_AVAILABLE ->
                    available = available.subtract(amount);

                case REFUND_FROM_HELD ->
                    held = held.subtract(amount);

                case REFUND_RESERVE_FROM_PENDING -> {
                    pending = pending.subtract(amount);
                    refundReserved = refundReserved.add(amount);
                }

                case REFUND_RESERVE_FROM_AVAILABLE -> {
                    available = available.subtract(amount);
                    refundReserved = refundReserved.add(amount);
                }

                case REFUND_RESERVE_FROM_HELD -> {
                    held = held.subtract(amount);
                    refundReserved = refundReserved.add(amount);
                }

                case REFUND_RELEASE_TO_PENDING -> {
                    refundReserved = refundReserved.subtract(amount);
                    pending = pending.add(amount);
                }

                case REFUND_RELEASE_TO_AVAILABLE -> {
                    refundReserved = refundReserved.subtract(amount);
                    available = available.add(amount);
                }

                case REFUND_RELEASE_TO_HELD -> {
                    refundReserved = refundReserved.subtract(amount);
                    held = held.add(amount);
                }

                case REFUND_SETTLE ->
                    refundReserved = refundReserved.subtract(amount);

                case PENALTY_ASSESSED -> {
                    if (includePenaltyLiability) {
                        outstandingPenalty = outstandingPenalty.add(amount);
                    }
                }

                case PENALTY_RECOVERED -> {
                    available = available.subtract(amount);

                    if (includePenaltyLiability) {
                        outstandingPenalty = outstandingPenalty.subtract(amount);
                    }
                }
            }

            // Reject events that consume more than the available balance.
            if (pending.signum() < 0
                    || available.signum() < 0
                    || held.signum() < 0
                    || payoutReserved.signum() < 0
                    || refundReserved.signum() < 0
                    || outstandingPenalty.signum() < 0) {
                throw new IllegalStateException(
                        "Ledger event creates a negative earnings balance: "
                                + entry.getEventKey());
            }
        }

        return new EarningsBalance(
                pending,
                available,
                held,
                paidOut,
                payoutReserved,
                refundReserved,
                outstandingPenalty);
    }
}
