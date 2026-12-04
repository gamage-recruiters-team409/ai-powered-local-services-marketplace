package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Claims cancellation settlements using optimistic locking.
 *
 * Stale processing claims can be recovered after the claim timeout.
 * Financial operations must independently preserve idempotency.
 */
@Service
public class BookingCancellationClaimService {

    private static final Duration CLAIM_TIMEOUT = Duration.ofMinutes(10);

    private final BookingCancellationSettlementRepository repository;

    public BookingCancellationClaimService(
            BookingCancellationSettlementRepository repository) {

        this.repository = Objects.requireNonNull(
                repository, "Settlement repository is required");
    }

    /**
     * Attempts to acquire a processing claim for an unfinished settlement.
     *
     * @return the persisted claimed settlement, or empty when unavailable
     */
    public Optional<BookingCancellationSettlement> claim(String bookingId) {

        if (bookingId == null || bookingId.isBlank()) {
            throw new IllegalArgumentException("Booking ID is required");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Settlement claim requires no active transaction");
        }

        String normalizedBookingId = bookingId.trim();

        BookingCancellationSettlement settlement = repository
                .findById(normalizedBookingId)
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation settlement was not found"));

        settlement.validateFinancialSnapshot();

        if (!normalizedBookingId.equals(settlement.getBookingId())) {
            throw new IllegalStateException(
                    "Cancellation settlement booking identity mismatch");
        }

        if (settlement.getVersion() == null
                || settlement.getVersion() < 0) {

            throw new IllegalStateException(
                    "Persisted settlement version is required");
        }

        BookingCancellationSettlementStatus status = settlement.getStatus();

        if (status == null || settlement.getUpdatedAt() == null) {
            throw new IllegalStateException(
                    "Settlement processing metadata is missing");
        }

        if (status == BookingCancellationSettlementStatus.COMPLETED
                || status == BookingCancellationSettlementStatus.FAILED) {

            return Optional.empty();
        }

        Instant now = Instant.now();

        if (settlement.getUpdatedAt().isAfter(now)) {
            throw new IllegalStateException(
                    "Settlement update time is in the future");
        }

        if (status == BookingCancellationSettlementStatus.PROCESSING
                && settlement.getUpdatedAt()
                        .plus(CLAIM_TIMEOUT)
                        .isAfter(now)) {

            return Optional.empty();
        }

        settlement.markProcessing(now);

        try {

            BookingCancellationSettlement claimed = repository.save(settlement);

            return Optional.of(Objects.requireNonNull(
                    claimed, "Persisted settlement claim is required"));

        } catch (OptimisticLockingFailureException exception) {

            // Another worker updated the settlement first.
            return Optional.empty();
        }
    }
}