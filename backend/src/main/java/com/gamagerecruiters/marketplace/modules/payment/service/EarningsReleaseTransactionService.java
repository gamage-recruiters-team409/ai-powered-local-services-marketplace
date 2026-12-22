package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.DisputePayoutHold;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;

/**
 * Releases matured provider earnings from pending to available.
 *
 * Financial eligibility and payment-specific ledger balances are
 * evaluated inside the same transaction as the ledger append.
 */
@Service
public class EarningsReleaseTransactionService {
    private FinancialNotificationService financialNotifications = FinancialNotificationService.none();

    @org.springframework.beans.factory.annotation.Autowired
    void setFinancialNotifications(FinancialNotificationService notifications) {
        this.financialNotifications = java.util.Objects.requireNonNull(notifications);
    }

    private static final Duration MATURITY_DURATION = Duration.ofHours(72);

    private static final String SUPPORTED_CURRENCY = "LKR";

    private final PaymentPersistenceService paymentPersistenceService;
    private final BookingFacade bookingFacade;
    private final CompletionLookup completionLookup;
    private final BookingCancellationEligibilityService cancellationEligibilityService;
    private final DisputePayoutHoldRepository holdRepository;
    private final EarningsLedgerRepository ledgerRepository;
    private final EarningsBalanceCalculator balanceCalculator;
    private final EarningsLedgerTransactionService ledgerTransactionService;
    private final MongoTemplate mongoTemplate;
    private final TransactionTemplate transactionTemplate;

    public EarningsReleaseTransactionService(
            PaymentPersistenceService paymentPersistenceService,
            BookingFacade bookingFacade,
            CompletionLookup completionLookup,
            DisputePayoutHoldRepository holdRepository,
            EarningsLedgerRepository ledgerRepository,
            EarningsBalanceCalculator balanceCalculator,
            EarningsLedgerTransactionService ledgerTransactionService,
            MongoTemplate mongoTemplate,
            PlatformTransactionManager transactionManager,
            BookingCancellationEligibilityService cancellationEligibilityService) {

        this.paymentPersistenceService = Objects.requireNonNull(paymentPersistenceService);

        this.bookingFacade = Objects.requireNonNull(bookingFacade);

        this.completionLookup = Objects.requireNonNull(completionLookup);

        this.cancellationEligibilityService =
                Objects.requireNonNull(cancellationEligibilityService);

        this.holdRepository = Objects.requireNonNull(holdRepository);

        this.ledgerRepository = Objects.requireNonNull(ledgerRepository);

        this.balanceCalculator = Objects.requireNonNull(balanceCalculator);

        this.ledgerTransactionService = Objects.requireNonNull(ledgerTransactionService);

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);

        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager));
    }

    /**
     * Attempts to release the remaining eligible pending earnings
     * associated with one payment.
     */
    public ReleaseResult releaseMaturedEarnings(String paymentId) {

        String normalizedId = requireText(paymentId, "Payment ID");

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Earnings release requires an independent transaction");
        }

        return Objects.requireNonNull(
                transactionTemplate.execute(
                        status -> releaseAtomically(normalizedId)),
                "Earnings release result is required");
    }

    private ReleaseResult releaseAtomically(String paymentId) {

        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(
                        mongoTemplate.getMongoDatabaseFactory())) {

            throw new IllegalStateException(
                    "Earnings release requires an active MongoDB transaction");
        }

        Payment payment = paymentPersistenceService
                .findPaymentById(paymentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found: " + paymentId));

        if (!paymentId.equals(payment.getId())) {
            throw new IllegalStateException(
                    "Payment identity mismatch");
        }

        if (!SUPPORTED_CURRENCY.equals(payment.getCurrency())) {
            return ReleaseResult.NOT_ELIGIBLE;
        }

        if (payment.getStatus() != PaymentStatus.CAPTURED
                && payment.getStatus() != PaymentStatus.PARTIALLY_REFUNDED
                && payment.getStatus() != PaymentStatus.RELEASED) {

            return ReleaseResult.NOT_ELIGIBLE;
        }

        if (payment.getRefundReservationToken() != null
                || payment.getCheckoutReservationToken() != null) {

            return ReleaseResult.NOT_ELIGIBLE;
        }

        Instant now = Instant.now();

        if (payment.getPaidAt() == null
                || payment.getPaidAt().isAfter(now)
                || (payment.getRecurringSeriesPaymentId() == null
                    && (payment.getGatewayPaymentIntentId() == null
                        || payment.getGatewayPaymentIntentId().isBlank()))) {

            throw new IllegalStateException(
                    "Verified payment capture evidence is required");
        }

        if (payment.getRecurringSeriesPaymentId() != null) {
            new PaymentCaptureEvidenceResolver(mongoTemplate)
                    .resolvePaymentIntent(payment);
        }

        String bookingId = requireText(
                payment.getBookingId(), "Booking ID");

        var participants = Objects.requireNonNull(
                bookingFacade.getBookingParticipants(bookingId),
                "Booking participants are required");

        if (!bookingId.equals(participants.bookingId())
                || payment.getCustomerId() == null
                || !payment.getCustomerId().equals(
                        participants.customerId())) {

            throw new IllegalStateException(
                    "Payment booking ownership mismatch");
        }

        String providerId = requireText(
                participants.providerId(), "Provider ID");

        if (participants.status() == BookingStatus.CANCELLED_BY_CUSTOMER) {

            var eligibility = cancellationEligibilityService.evaluate(
                    bookingId,
                    paymentId,
                    payment.getCustomerId(),
                    providerId,
                    payment.getCurrency(),
                    payment.getStatus(),
                    payment.getAmount(),
                    payment.getCommissionAmount(),
                    payment.getRefundedAmount() == null
                            ? BigDecimal.ZERO
                            : payment.getRefundedAmount(),
                    now);

            if (eligibility.isEmpty()) {
                return ReleaseResult.NOT_ELIGIBLE;
            }

            if (!eligibility.get().isMatured(now)) {
                return ReleaseResult.NOT_MATURED;
            }

        } else {

            if (participants.status() != BookingStatus.COMPLETED) {
                return ReleaseResult.NOT_ELIGIBLE;
            }

            var confirmedAt = Objects.requireNonNull(
                    completionLookup.findConfirmedAt(bookingId),
                    "Completion lookup result is required");

            if (confirmedAt.isEmpty()) {
                return ReleaseResult.NOT_ELIGIBLE;
            }

            Instant completionTime = confirmedAt.get();

            if (completionTime.isAfter(now)
                    || completionTime.isBefore(payment.getPaidAt())) {

                throw new IllegalStateException(
                        "Invalid completion timestamp");
            }

            if (completionTime.plus(MATURITY_DURATION).isAfter(now)) {
                return ReleaseResult.NOT_MATURED;
            }
        }

        if (hasActiveDisputeHold(bookingId)) {
            return ReleaseResult.NOT_ELIGIBLE;
        }

        List<EarningsLedgerEntry> entries = Objects.requireNonNull(
                ledgerRepository.findByPaymentIdOrderByCreatedAtDesc(
                        paymentId),
                "Payment ledger history is required");

        if (entries.isEmpty()) {
            return ReleaseResult.NOT_RECOGNIZED;
        }

        String recognitionKey = "earning-pending:" + paymentId;
        String releaseKey = "earning-available:" + paymentId;

        EarningsLedgerEntry recognition = null;
        EarningsLedgerEntry existingRelease = null;

        for (EarningsLedgerEntry entry : entries) {

            Objects.requireNonNull(entry, "Ledger entry is required");
            entry.validate();

            if (!paymentId.equals(entry.getPaymentId())
                    || !bookingId.equals(entry.getBookingId())
                    || !providerId.equals(entry.getProviderId())
                    || !SUPPORTED_CURRENCY.equals(entry.getCurrency())) {

                throw new IllegalStateException(
                        "Payment ledger ownership mismatch");
            }

            if (entry.getEventType() == EarningsLedgerEventType.EARNING_PENDING) {

                if (recognition != null
                        || !recognitionKey.equals(entry.getEventKey())) {

                    throw new IllegalStateException(
                            "Invalid earnings recognition history");
                }

                recognition = entry;
            }

            if (entry.getEventType() == EarningsLedgerEventType.EARNING_AVAILABLE) {

                if (existingRelease != null
                        || !releaseKey.equals(entry.getEventKey())) {

                    throw new IllegalStateException(
                            "Invalid earnings release history");
                }

                existingRelease = entry;
            }
        }

        if (recognition == null) {
            return ReleaseResult.NOT_RECOGNIZED;
        }

        var balance = balanceCalculator.calculateForPayment(entries);

        if (existingRelease != null) {

            if (balance.pending().signum() != 0) {
                throw new IllegalStateException(
                        "Released payment has unresolved pending earnings");
            }

            return ReleaseResult.ALREADY_RELEASED;
        }

        if (balance.held().signum() > 0
                || balance.refundReserved().signum() > 0
                || balance.payoutReserved().signum() > 0) {

            return ReleaseResult.NOT_ELIGIBLE;
        }

        BigDecimal amount = balance.pending();

        if (amount.signum() < 0 || amount.scale() > 2) {
            throw new IllegalStateException(
                    "Invalid pending earnings balance");
        }

        if (amount.signum() == 0) {
            return ReleaseResult.NO_PENDING_EARNINGS;
        }

        if (amount.compareTo(recognition.getAmount()) > 0) {
            throw new IllegalStateException(
                    "Pending earnings exceed recognized earnings");
        }

        BigDecimal remainingEntitlement =
                new RefundCommissionCalculator()
                        .calculateRemainingProviderEarnings(
                                payment.getAmount(),
                                payment.getCommissionAmount(),
                                payment.getRefundedAmount());

        if (amount.compareTo(remainingEntitlement) > 0) {
            throw new IllegalStateException(
                    "Pending earnings exceed refund-adjusted provider entitlement");
        }

        claimPaymentSnapshot(payment);

        EarningsLedgerEntry release = new EarningsLedgerEntry();

        release.setEventKey(releaseKey);
        release.setPaymentId(paymentId);
        release.setBookingId(bookingId);
        release.setProviderId(providerId);
        release.setEventType(EarningsLedgerEventType.EARNING_AVAILABLE);
        release.setAmount(amount);
        release.setCurrency(SUPPORTED_CURRENCY);
        release.setCreatedAt(now);

        release.validate();

        EarningsLedgerEntry committed = Objects.requireNonNull(
                ledgerTransactionService.appendAtomically(release),
                "Committed earnings release event is required");

        if (!releaseKey.equals(committed.getEventKey())
                || committed.getSequenceNumber() == null
                || amount.compareTo(committed.getAmount()) != 0) {

            throw new IllegalStateException(
                    "Committed earnings release does not match request");
        }

        financialNotifications.send("EARNINGS_AVAILABLE", providerId, bookingId);
        return ReleaseResult.RELEASED;
    }

    /**
     * Serializes earnings release with competing payment updates.
     * The recognition marker and payment lifecycle remain unchanged.
     */
    private void claimPaymentSnapshot(Payment payment) {

        Query query = Query.query(
                Criteria.where("_id").is(payment.getId())
                        .and("bookingId").is(payment.getBookingId())
                        .and("customerId").is(payment.getCustomerId())
                        .and("status").is(payment.getStatus())
                        .and("amount").is(payment.getAmount())
                        .and("commissionAmount")
                        .is(payment.getCommissionAmount())
                        .and("refundedAmount")
                        .is(payment.getRefundedAmount())
                        .and("currency").is(payment.getCurrency())
                        .and("paidAt").is(payment.getPaidAt())
                        .and("recurringSeriesPaymentId")
                        .is(payment.getRecurringSeriesPaymentId())
                        .and("gatewayPaymentIntentId")
                        .is(payment.getGatewayPaymentIntentId())
                        .and("refundReservationToken").is(null)
                        .and("checkoutReservationToken").is(null));

        if (payment.getRecurringSeriesPaymentId() != null) {
            query.addCriteria(Criteria.where("categoryId").is(payment.getCategoryId())
                    .and("commissionRate").is(payment.getCommissionRate())
                    .and("gatewayRef").is(null));
        }

        Update update = new Update()
                .set("earningsReleaseWriteToken",
                        UUID.randomUUID().toString())
                .set("updatedAt", Instant.now());

        long modifiedCount = mongoTemplate
                .updateFirst(query, update, Payment.class)
                .getModifiedCount();

        if (modifiedCount != 1) {
            throw new IllegalStateException(
                    "Payment changed before earnings release");
        }
    }

    private boolean hasActiveDisputeHold(String bookingId) {

        List<DisputePayoutHold> holds = Objects.requireNonNull(
                holdRepository.findByBookingId(bookingId),
                "Dispute hold history is required");

        return holds.stream().anyMatch(hold -> {

            Objects.requireNonNull(hold, "Dispute hold is required");

            String status = Objects.requireNonNull(
                    hold.getStatus(), "Dispute hold status is required")
                    .name();

            return "PENDING".equals(status)
                    || "APPLIED".equals(status)
                    || "SETTLING".equals(status);
        });
    }

    private static String requireText(
            String value, String fieldName) {

        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())) {

            throw new IllegalArgumentException(
                    fieldName + " must be normalized and non-blank");
        }

        return value;
    }

    public enum ReleaseResult {
        RELEASED,
        ALREADY_RELEASED,
        NOT_ELIGIBLE,
        NOT_MATURED,
        NOT_RECOGNIZED,
        NO_PENDING_EARNINGS
    }
}