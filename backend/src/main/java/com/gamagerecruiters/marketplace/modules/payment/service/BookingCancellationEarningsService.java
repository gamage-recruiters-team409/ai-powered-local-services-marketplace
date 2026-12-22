package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Recognizes provider earnings retained after a verified
 * customer cancellation settlement.
 *
 * Reuses the original commission snapshot and atomic earnings
 * recognition workflow without changing the booking status.
 */
@Service
public class BookingCancellationEarningsService {

    private final BookingCancellationSettlementRepository repository;
    private final PaymentPersistenceService paymentPersistenceService;
    private final BookingFacade bookingFacade;
    private final BookingCancellationRefundProcessor refundProcessor;
    private final EarningsRecognitionTransactionService recognitionService;

    private final PaymentCaptureEvidenceResolver captureEvidenceResolver;

    public BookingCancellationEarningsService(
            PaymentCaptureEvidenceResolver captureEvidenceResolver,
            BookingCancellationSettlementRepository repository,
            PaymentPersistenceService paymentPersistenceService,
            BookingFacade bookingFacade,
            BookingCancellationRefundProcessor refundProcessor,
            EarningsRecognitionTransactionService recognitionService) {

        this.repository = Objects.requireNonNull(repository);

        this.captureEvidenceResolver = Objects.requireNonNull(captureEvidenceResolver);
        this.paymentPersistenceService = Objects.requireNonNull(paymentPersistenceService);

        this.bookingFacade = Objects.requireNonNull(bookingFacade);

        this.refundProcessor = Objects.requireNonNull(refundProcessor);

        this.recognitionService = Objects.requireNonNull(recognitionService);
    }

    /**
     * Records the refund-adjusted provider entitlement using
     * the persisted cancellation settlement.
     *
     * Zero provider entitlement does not create a ledger event.
     */
    public Optional<EarningsLedgerEntry> recognizeRetainedEarnings(
            String bookingId) {

        requireBackgroundContext();

        if (bookingId == null
                || bookingId.isBlank()
                || !bookingId.equals(bookingId.trim())) {

            throw new IllegalArgumentException(
                    "Booking ID must be normalized and non-blank");
        }

        BookingCancellationSettlement settlement = repository
                .findById(bookingId)
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation settlement not found"));

        settlement.validateFinancialSnapshot();

        if (!bookingId.equals(settlement.getBookingId())) {

            throw new IllegalStateException(
                    "Cancellation settlement identity mismatch");
        }

        if (settlement.getStatus() != BookingCancellationSettlementStatus.PROCESSING) {

            throw new IllegalStateException(
                    "Cancellation settlement must be processing");
        }

        BigDecimal retainedAmount = settlement.getCapturedAmount()
                .subtract(settlement.getRefundAmount());

        if (retainedAmount.signum() == 0) {
            return Optional.empty();
        }

        if (settlement.getCancelledBy() != BookingParty.CUSTOMER
                || settlement.getPenaltyAmount().signum() != 0) {

            throw new IllegalStateException(
                    "Retained earnings require an eligible customer cancellation");
        }

        verifyRefundOutcome(settlement);

        Payment payment = paymentPersistenceService
                .findPaymentById(settlement.getPaymentId())
                .orElseThrow(() -> new IllegalStateException(
                        "Cancellation payment not found"));

        validatePayment(settlement, payment);

        var participants = Objects.requireNonNull(
                bookingFacade.getBookingParticipants(bookingId),
                "Booking participants are required");

        if (!bookingId.equals(participants.bookingId())
                || !settlement.getCustomerId()
                        .equals(participants.customerId())
                || !settlement.getProviderId()
                        .equals(participants.providerId())
                || participants.status() != BookingStatus.CANCELLED_BY_CUSTOMER) {

            throw new IllegalStateException(
                    "Cancellation booking ownership or status mismatch");
        }

        BigDecimal providerEntitlement = new RefundCommissionCalculator()
                .calculateRemainingProviderEarnings(
                        payment.getAmount(),
                        payment.getCommissionAmount(),
                        settlement.getRefundAmount());

        if (providerEntitlement.signum() == 0) {
            return Optional.empty();
        }

        if (providerEntitlement.signum() < 0
                || providerEntitlement.compareTo(retainedAmount) > 0) {

            throw new IllegalStateException(
                    "Invalid retained provider entitlement");
        }

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey(
                "earning-pending:" + payment.getId());

        entry.setPaymentId(payment.getId());
        entry.setBookingId(bookingId);
        entry.setProviderId(settlement.getProviderId());
        entry.setCurrency(settlement.getCurrency());

        entry.setEventType(
                EarningsLedgerEventType.EARNING_PENDING);

        entry.setAmount(providerEntitlement);
        entry.setCreatedAt(Instant.now());

        entry.validate();

        EarningsLedgerEntry committed = Objects.requireNonNull(
                recognitionService.recognizeAtomically(payment, entry),
                "Committed cancellation earnings event is required");

        if (!entry.getEventKey().equals(committed.getEventKey())
                || !entry.getPaymentId().equals(committed.getPaymentId())
                || !entry.getBookingId().equals(committed.getBookingId())
                || !entry.getProviderId().equals(committed.getProviderId())
                || !entry.getCurrency().equals(committed.getCurrency())
                || committed.getEventType() != EarningsLedgerEventType.EARNING_PENDING
                || committed.getSequenceNumber() == null
                || committed.getAmount() == null
                || providerEntitlement.compareTo(
                        committed.getAmount()) != 0) {

            throw new IllegalStateException(
                    "Committed cancellation earnings do not match entitlement");
        }

        return Optional.of(committed);
    }

    private void verifyRefundOutcome(
            BookingCancellationSettlement settlement) {

        var result = Objects.requireNonNull(
                refundProcessor.processRefund(settlement),
                "Cancellation refund result is required");

        boolean refundRequired = settlement.getRefundAmount().signum() > 0;

        var expectedStatus = refundRequired
                ? BookingCancellationRefundProcessor.RefundProcessingStatus.SUCCEEDED
                : BookingCancellationRefundProcessor.RefundProcessingStatus.NOT_REQUIRED;

        if (result.status() != expectedStatus) {

            throw new IllegalStateException(
                    "Cancellation refund has not been successfully resolved");
        }
    }

    private void validatePayment(
            BookingCancellationSettlement settlement,
            Payment payment) {

        if (!settlement.getPaymentId().equals(payment.getId())
                || !settlement.getBookingId().equals(payment.getBookingId())
                || !settlement.getCustomerId().equals(payment.getCustomerId())
                || !settlement.getCurrency().equals(payment.getCurrency())
                || !"LKR".equals(payment.getCurrency())) {

            throw new IllegalStateException(
                    "Cancellation payment identity mismatch");
        }

        if (payment.getAmount() == null
                || payment.getCommissionAmount() == null
                || settlement.getCapturedAmount()
                        .compareTo(payment.getAmount()) != 0
                || settlement.getOriginalCommissionAmount()
                        .compareTo(payment.getCommissionAmount()) != 0) {

            throw new IllegalStateException(
                    "Cancellation payment financial snapshot mismatch");
        }

        if (payment.getPaidAt() == null
                || payment.getPaidAt().isAfter(
                        settlement.getCancelledAt())
                || (payment.getRecurringSeriesPaymentId() == null
                    && (payment.getGatewayPaymentIntentId() == null
                        || payment.getGatewayPaymentIntentId().isBlank()))) {

            throw new IllegalStateException(
                    "Verified cancellation payment capture is required");
        }

        if (payment.getRecurringSeriesPaymentId() != null) {
            captureEvidenceResolver.resolvePaymentIntent(payment);
        }

        if (payment.getRefundReservationToken() != null
                || payment.getCheckoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Cancellation payment has an active financial reservation");
        }

        BigDecimal refundedAmount = payment.getRefundedAmount() == null
                ? BigDecimal.ZERO
                : payment.getRefundedAmount();

        if (refundedAmount.compareTo(
                settlement.getRefundAmount()) != 0) {

            throw new IllegalStateException(
                    "Cancellation payment refund amount mismatch");
        }

        PaymentStatus expectedStatus = settlement.getRefundAmount().signum() > 0
                ? PaymentStatus.PARTIALLY_REFUNDED
                : PaymentStatus.CAPTURED;

        if (payment.getStatus() != expectedStatus) {

            throw new IllegalStateException(
                    "Cancellation payment status mismatch");
        }
    }

    private static void requireBackgroundContext() {

        if (RequestContextHolder.getRequestAttributes() != null
                || SecurityContextHolder.getContext()
                        .getAuthentication() != null
                || TransactionSynchronizationManager
                        .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Cancellation earnings require an independent background context");
        }
    }
}