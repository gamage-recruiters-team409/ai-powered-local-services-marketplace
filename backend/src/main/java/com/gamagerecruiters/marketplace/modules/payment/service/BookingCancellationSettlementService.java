package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Objects;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Accepts and durably persists paid booking cancellation settlements.
 *
 * Repeated requests reuse the original financial snapshot rather than
 * recalculating amounts using potentially changed platform settings.
 */
@Service
public class BookingCancellationSettlementService {

    private final BookingCancellationSettlementRepository repository;

    private final BookingCancellationValidationService validationService;

    public BookingCancellationSettlementService(
            BookingCancellationSettlementRepository repository,
            BookingCancellationValidationService validationService) {

        this.repository = Objects.requireNonNull(
                repository, "Settlement repository is required");

        this.validationService = Objects.requireNonNull(
                validationService, "Cancellation validation service is required");
    }

    /**
     * Accepts a cancellation settlement from the trusted WP05
     * background workflow after the booking cancellation is committed.
     *
     * Acceptance does not indicate that the refund or penalty
     * processing has completed.
     */
    public BookingCancellationSettlement settleBookingCancellation(
            String bookingId,
            BigDecimal refundAmount,
            BigDecimal penaltyAmount,
            String idempotencyKey) {

        requireTrustedBackgroundContext();

        String normalizedBookingId = requireText(bookingId, "Booking ID");

        String normalizedKey = requireText(idempotencyKey, "Idempotency key");

        if (!("cancel-" + normalizedBookingId).equals(normalizedKey)) {

            throw new IllegalArgumentException(
                    "Invalid cancellation idempotency key");
        }

        BigDecimal normalizedRefund = requireMoney(refundAmount, "Refund amount");

        BigDecimal normalizedPenalty = requireMoney(penaltyAmount, "Penalty amount");

        // Resolve existing settlements before reading current policy.
        BookingCancellationSettlement existing = repository
                .findById(normalizedBookingId)
                .orElse(null);

        if (existing != null) {

            return validateExistingSettlement(
                    existing,
                    normalizedBookingId,
                    normalizedKey,
                    normalizedRefund,
                    normalizedPenalty);
        }

        BookingCancellationSettlement candidate = validationService.validateNewSettlement(
                normalizedBookingId,
                normalizedRefund,
                normalizedPenalty,
                normalizedKey);

        Objects.requireNonNull(
                candidate, "Validated settlement is required");

        validateExistingSettlement(
                candidate,
                normalizedBookingId,
                normalizedKey,
                normalizedRefund,
                normalizedPenalty);

        try {

            // Insert rather than save to prevent replacing
            // an existing settlement during concurrent requests.
            return repository.insert(candidate);

        } catch (DuplicateKeyException exception) {

            // Another request may have committed the same settlement.
            BookingCancellationSettlement committed = repository
                    .findById(normalizedBookingId)
                    .orElseThrow(() -> exception);

            return validateExistingSettlement(
                    committed,
                    normalizedBookingId,
                    normalizedKey,
                    normalizedRefund,
                    normalizedPenalty);
        }
    }

    private BookingCancellationSettlement validateExistingSettlement(
            BookingCancellationSettlement settlement,
            String bookingId,
            String idempotencyKey,
            BigDecimal refundAmount,
            BigDecimal penaltyAmount) {

        settlement.validateFinancialSnapshot();

        if (!bookingId.equals(settlement.getBookingId())
                || !idempotencyKey.equals(
                        settlement.getIdempotencyKey())
                || refundAmount.compareTo(
                        settlement.getRefundAmount()) != 0
                || penaltyAmount.compareTo(
                        settlement.getPenaltyAmount()) != 0) {

            throw new IllegalStateException(
                    "Cancellation settlement conflicts with the original request");
        }

        if (settlement.getStatus() == null) {

            throw new IllegalStateException(
                    "Cancellation settlement status is missing");
        }

        return settlement;
    }

    private static void requireTrustedBackgroundContext() {

        if (RequestContextHolder.getRequestAttributes() != null
                || SecurityContextHolder.getContext()
                        .getAuthentication() != null) {

            throw new IllegalStateException(
                    "Cancellation settlement requires an internal background context");
        }

        // Acceptance must follow the committed booking cancellation.
        // Duplicate-key recovery must not run inside an aborted transaction.
        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Cancellation settlement acceptance requires no active transaction");
        }
    }

    private static String requireText(
            String value,
            String field) {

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