package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;

/**
 * Recovers outstanding provider penalties from eligible available earnings.
 *
 * Recovery is committed independently before a new payout reservation.
 * Previously completed payouts and reserved funds are not modified.
 */
@Service
public class ProviderPenaltyRecoveryService {

    private static final String CURRENCY = "LKR";

    private static final Duration MATURITY_DURATION = Duration.ofHours(72);

    private final ProviderEarningsStateRepository stateRepository;
    private final EarningsLedgerRepository ledgerRepository;
    private final EarningsLedgerTransactionService ledgerTransactionService;
    private final BookingEarningsEligibilityService eligibilityService;
    private final TransactionTemplate transactionTemplate;

    public ProviderPenaltyRecoveryService(
            ProviderEarningsStateRepository stateRepository,
            EarningsLedgerRepository ledgerRepository,
            EarningsLedgerTransactionService ledgerTransactionService,
            BookingEarningsEligibilityService eligibilityService,
            PlatformTransactionManager transactionManager) {

        this.stateRepository = Objects.requireNonNull(stateRepository);

        this.ledgerRepository = Objects.requireNonNull(ledgerRepository);

        this.ledgerTransactionService = Objects.requireNonNull(ledgerTransactionService);

        this.eligibilityService = Objects.requireNonNull(eligibilityService);

        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager));
    }

    /**
     * Recovers eligible earnings without exceeding outstanding liability.
     *
     * @param providerId trusted financial provider identifier
     * @return committed recovery amount and remaining penalty balance
     */
    public RecoveryResult recoverOutstandingPenalty(String providerId) {

        requireText(providerId, "Provider ID");

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Penalty recovery requires an independent transaction");
        }

        return Objects.requireNonNull(
                transactionTemplate.execute(
                        status -> recoverAtomically(providerId)));
    }

    private RecoveryResult recoverAtomically(String providerId) {

        ProviderEarningsState identity = new ProviderEarningsState(providerId, CURRENCY);

        ProviderEarningsState state = stateRepository
                .findById(identity.getId())
                .orElse(null);

        if (state == null) {
            if (ledgerRepository.existsByProviderIdAndCurrency(
                    providerId, CURRENCY)) {

                throw new IllegalStateException(
                        "Existing earnings ledger requires state migration");
            }

            return new RecoveryResult(
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    CURRENCY);
        }

        validateState(state, providerId);

        BigDecimal outstanding = state.getOutstandingPenalty();

        if (outstanding.signum() == 0
                || state.getAvailable().signum() == 0) {

            return new RecoveryResult(
                    BigDecimal.ZERO,
                    outstanding,
                    CURRENCY);
        }

        List<EarningsLedgerEntry> history = ledgerRepository.findByProviderIdOrderByCreatedAtDesc(
                providerId);

        if (history == null || history.isEmpty()) {
            throw new IllegalStateException(
                    "Provider financial history is unavailable");
        }

        Map<String, Map<String, List<EarningsLedgerEntry>>> groups = groupHistory(history, providerId);

        BigDecimal remaining = outstanding;
        BigDecimal remainingAvailable = state.getAvailable();
        BigDecimal recovered = BigDecimal.ZERO;

        long sequence = state.getLastSequenceNumber();

        Instant now = Instant.now();

        for (var bookingGroup : groups.entrySet()) {

            if (remaining.signum() == 0
                    || remainingAvailable.signum() == 0) {
                break;
            }

            String bookingId = bookingGroup.getKey();

            for (var paymentGroup : bookingGroup.getValue().entrySet()) {

                if (remaining.signum() == 0
                        || remainingAvailable.signum() == 0) {
                    break;
                }

                String paymentId = paymentGroup.getKey();

                BigDecimal eligible = eligibilityService.calculateEligibleAvailable(
                        providerId,
                        CURRENCY,
                        bookingId,
                        paymentId,
                        paymentGroup.getValue(),
                        now,
                        MATURITY_DURATION);

                requireNonNegativeMoney(
                        eligible, "Eligible earnings");

                BigDecimal amount = eligible
                        .min(remaining)
                        .min(remainingAvailable);

                if (amount.signum() == 0) {
                    continue;
                }

                long expectedSequence = Math.addExact(sequence, 1L);

                EarningsLedgerEntry entry = recoveryEntry(
                        providerId,
                        bookingId,
                        paymentId,
                        amount,
                        expectedSequence,
                        now);

                EarningsLedgerEntry persisted = ledgerTransactionService.appendAtomically(entry);

                if (persisted == null
                        || !Long.valueOf(expectedSequence)
                                .equals(persisted.getSequenceNumber())
                        || !entry.getEventKey()
                                .equals(persisted.getEventKey())
                        || persisted.getAmount() == null
                        || amount.compareTo(persisted.getAmount()) != 0) {

                    throw new IllegalStateException(
                            "Penalty recovery ledger persistence mismatch");
                }

                sequence = expectedSequence;

                recovered = recovered.add(amount);
                remaining = remaining.subtract(amount);
                remainingAvailable = remainingAvailable.subtract(amount);
            }
        }

        return new RecoveryResult(
                recovered,
                remaining,
                CURRENCY);
    }

    private Map<String, Map<String, List<EarningsLedgerEntry>>> groupHistory(
            List<EarningsLedgerEntry> history,
            String providerId) {

        Map<String, Map<String, List<EarningsLedgerEntry>>> groups = new TreeMap<>();

        for (EarningsLedgerEntry entry : history) {

            if (entry == null
                    || !providerId.equals(entry.getProviderId())) {

                throw new IllegalStateException(
                        "Provider earnings history ownership mismatch");
            }

            if (!CURRENCY.equals(entry.getCurrency())) {
                continue;
            }

            entry.validate();

            requireText(entry.getBookingId(), "Booking ID");
            requireText(entry.getPaymentId(), "Payment ID");

            groups
                    .computeIfAbsent(
                            entry.getBookingId(),
                            ignored -> new TreeMap<>())
                    .computeIfAbsent(
                            entry.getPaymentId(),
                            ignored -> new ArrayList<>())
                    .add(entry);
        }

        return groups;
    }

    private EarningsLedgerEntry recoveryEntry(
            String providerId,
            String bookingId,
            String paymentId,
            BigDecimal amount,
            long expectedSequence,
            Instant now) {

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey(
                "penalty-recovery:"
                        + providerId.length()
                        + ":"
                        + providerId
                        + ":"
                        + CURRENCY
                        + ":"
                        + expectedSequence);

        entry.setProviderId(providerId);
        entry.setBookingId(bookingId);
        entry.setPaymentId(paymentId);
        entry.setCurrency(CURRENCY);
        entry.setEventType(
                EarningsLedgerEventType.PENALTY_RECOVERED);
        entry.setAmount(amount);
        entry.setCreatedAt(now);

        entry.validate();

        return entry;
    }

    private void validateState(
            ProviderEarningsState state,
            String providerId) {

        if (!providerId.equals(state.getProviderId())
                || !CURRENCY.equals(state.getCurrency())) {

            throw new IllegalStateException(
                    "Provider earnings state ownership mismatch");
        }

        requireNonNegativeMoney(
                state.getOutstandingPenalty(),
                "Outstanding penalty");

        requireNonNegativeMoney(
                state.getAvailable(),
                "Available earnings");

        if (state.getLastSequenceNumber() < 0) {
            throw new IllegalStateException(
                    "Invalid provider ledger sequence");
        }
    }

    private static void requireNonNegativeMoney(
            BigDecimal amount,
            String field) {

        if (amount == null
                || amount.signum() < 0
                || amount.scale() > 2) {

            throw new IllegalStateException(
                    "Invalid " + field);
        }
    }

    private static void requireText(
            String value,
            String field) {

        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())) {

            throw new IllegalArgumentException(
                    field + " is required and must be normalized");
        }
    }

    public record RecoveryResult(
            BigDecimal recoveredAmount,
            BigDecimal remainingPenalty,
            String currency) {
    }
}