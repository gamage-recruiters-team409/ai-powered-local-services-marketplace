package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Records provider cancellation penalties as outstanding financial liabilities.
 *
 * Penalty assessments are persisted through the existing atomic earnings
 * ledger mechanism and are idempotent for each cancelled booking.
 */
@Service
public class ProviderPenaltyAssessmentService {
    private FinancialNotificationService financialNotifications = FinancialNotificationService.none();
    @org.springframework.beans.factory.annotation.Autowired
    void setFinancialNotifications(FinancialNotificationService notifications) {
        this.financialNotifications = Objects.requireNonNull(notifications);
    }

    private static final String EVENT_KEY_PREFIX = "cancellation-penalty:";

    private final BookingCancellationSettlementRepository settlementRepository;
    private final EarningsLedgerService earningsLedgerService;

    public ProviderPenaltyAssessmentService(
            BookingCancellationSettlementRepository settlementRepository,
            EarningsLedgerService earningsLedgerService) {

        this.settlementRepository = Objects.requireNonNull(
                settlementRepository, "Settlement repository is required");

        this.earningsLedgerService = Objects.requireNonNull(
                earningsLedgerService, "Earnings ledger service is required");
    }

    /**
     * Assesses the penalty recorded in a persisted cancellation settlement.
     *
     * The caller must verify successful refund completion before invoking
     * this operation. The settlement's original penalty amount is reused
     * without recalculating the current platform penalty rate.
     *
     * @param bookingId cancelled booking identifier
     * @return committed penalty event, or empty when no penalty applies
     */
    public Optional<EarningsLedgerEntry> assessPenalty(String bookingId) {

        if (bookingId == null || bookingId.isBlank()) {
            throw new IllegalArgumentException("Booking ID is required");
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Penalty assessment requires an independent transaction boundary");
        }

        String normalizedBookingId = bookingId.trim();

        BookingCancellationSettlement settlement = settlementRepository
                .findById(normalizedBookingId)
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation settlement was not found"));

        settlement.validateFinancialSnapshot();

        if (!normalizedBookingId.equals(settlement.getBookingId())) {
            throw new IllegalStateException(
                    "Cancellation settlement booking identity mismatch");
        }

        BigDecimal penaltyAmount = settlement.getPenaltyAmount();

        if (penaltyAmount == null || penaltyAmount.signum() < 0) {
            throw new IllegalStateException(
                    "Cancellation settlement contains an invalid penalty amount");
        }

        if (penaltyAmount.signum() == 0) {
            return Optional.empty();
        }

        EarningsLedgerEntry assessment = new EarningsLedgerEntry();

        assessment.setEventKey(
                EVENT_KEY_PREFIX + settlement.getBookingId());

        assessment.setBookingId(settlement.getBookingId());
        assessment.setPaymentId(settlement.getPaymentId());
        assessment.setProviderId(settlement.getProviderId());
        assessment.setCurrency(settlement.getCurrency());
        assessment.setEventType(EarningsLedgerEventType.PENALTY_ASSESSED);
        assessment.setAmount(penaltyAmount);
        assessment.setCreatedAt(Instant.now());

        var committed = earningsLedgerService.appendEvent(assessment); financialNotifications.sendCommittedPenalty(settlement.getProviderId(), settlement.getBookingId()); return Optional.of(committed);
    }
}