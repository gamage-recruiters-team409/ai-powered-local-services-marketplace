package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundReservation;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentRefundGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentRefundGateway.RefundResult;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies refund execution safety without contacting Stripe
 * or requiring a running MongoDB instance.
 */
class RefundExecutionServiceTest {

    private static final String PAYMENT_ID = "pay_123";
    private static final String BOOKING_ID = "booking_123";
    private static final String OPERATION_ID = "refund_123";
    private static final String SESSION_ID = "cs_test_123";
    private static final String INTENT_ID = "pi_test123";
    private static final String CURRENCY = "LKR";
    private static final String EXPIRED_KEY =
            "expired-payment-refund:" + PAYMENT_ID;

    private static final BigDecimal AMOUNT =
            new BigDecimal("100.00");

    private RefundFinalizationService finalizationService;
    private PaymentCheckoutGateway checkoutGateway;
    private StripePaymentReconciliationTransactionService reconciliationTransactionService;
    private PaymentRefundGateway refundGateway;
    private RefundOperationRepository refundRepository;
    private PaymentRepository paymentRepository;
    private MongoTemplate mongoTemplate;
    private RefundExecutionService service;

    private Payment payment;
    private RefundOperation pending;
    private RefundOperation claimed;
    private RefundOperation reconciliationRequired;

    @BeforeEach
    void setUp() {
        finalizationService = mock(RefundFinalizationService.class);
        checkoutGateway = mock(PaymentCheckoutGateway.class);
        reconciliationTransactionService = mock(StripePaymentReconciliationTransactionService.class);
        refundGateway = mock(PaymentRefundGateway.class);
        refundRepository = mock(RefundOperationRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        mongoTemplate = mock(MongoTemplate.class);

        when(mongoTemplate.getMongoDatabaseFactory())
                .thenReturn(mock(MongoDatabaseFactory.class));

        service = new RefundExecutionService(
                mock(RefundTransactionService.class),
                finalizationService,
                refundGateway,
                checkoutGateway,
                reconciliationTransactionService,
                refundRepository,
                paymentRepository,
                mongoTemplate);
    }

    /**
     * Builds a valid full-refund reservation before earnings recognition.
     */
    private void prepareReservation(String key) {

        payment = new Payment();
        payment.setId(PAYMENT_ID);
        payment.setBookingId(BOOKING_ID);
        payment.setCustomerId("customer_123");
        payment.setGatewayRef(SESSION_ID);
        payment.setGatewayPaymentIntentId(INTENT_ID);
        payment.setAmount(AMOUNT);
        payment.setCurrency(CURRENCY);
        payment.setCommissionAmount(new BigDecimal("10.00"));
        payment.setCommissionRate(new BigDecimal("0.10"));
        payment.setRefundedAmount(BigDecimal.ZERO);
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setPaidAt(Instant.now());
        payment.setRefundReservedAt(Instant.now());
        payment.setRefundReservationToken(key);

        pending = operation(key, RefundStatus.PENDING);
        claimed = operation(key, RefundStatus.PROCESSING);

        if (EXPIRED_KEY.equals(key)) {
            when(reconciliationTransactionService
                    .recoverExpiredPaymentRefund(PAYMENT_ID))
                    .thenReturn(pending);
        }

        reconciliationRequired = mock(RefundOperation.class);

        when(refundRepository.findById(OPERATION_ID))
                .thenReturn(Optional.of(pending));

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        when(mongoTemplate.exists(any(Query.class), eq(Payment.class)))
                .thenReturn(true);

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of(pending));

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(RefundOperation.class)))
                .thenReturn(claimed);
    }

    private RefundOperation operation(String key, RefundStatus status) {

        RefundOperation operation = mock(RefundOperation.class);

        when(operation.getId()).thenReturn(OPERATION_ID);
        when(operation.getPaymentId()).thenReturn(PAYMENT_ID);
        when(operation.getBookingId()).thenReturn(BOOKING_ID);
        when(operation.getIdempotencyKey()).thenReturn(key);
        when(operation.getAmount()).thenReturn(AMOUNT);
        when(operation.getCurrency()).thenReturn(CURRENCY);
        when(operation.getGatewayPaymentReference()).thenReturn(INTENT_ID);
        when(operation.getStatus()).thenReturn(status);
        when(operation.getVersion()).thenReturn(1L);

        when(operation.getReservation()).thenReturn(
                new RefundReservation(
                        PaymentStatus.CAPTURED,
                        BigDecimal.ZERO,
                        new BigDecimal("10.00"),
                        new BigDecimal("90.00"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        "provider_123",
                        true));

        return operation;
    }

    private VerifiedCheckoutPayment verifiedPayment() {
        return new VerifiedCheckoutPayment(
                SESSION_ID,
                PAYMENT_ID,
                INTENT_ID,
                AMOUNT,
                CURRENCY);
    }

    private void expectReconciliation() {
        when(finalizationService.markRequiresReconciliation(OPERATION_ID))
                .thenReturn(reconciliationRequired);
    }

    private void assertExecutionBlocked() {

        assertSame(reconciliationRequired,
                service.executeReservedRefund(OPERATION_ID));

        verifyNoInteractions(refundGateway);

        verify(finalizationService)
                .markRequiresReconciliation(OPERATION_ID);

        verify(finalizationService, never())
                .finalizeRefund(anyString(), any());
    }

    @Test
    void verifiedExpiredPaymentExecutesRefundAfterAtomicClaim() {

        prepareReservation(EXPIRED_KEY);

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenReturn(Optional.of(verifiedPayment()));

        RefundResult result = mock(RefundResult.class);
        RefundOperation finalized = mock(RefundOperation.class);

        when(refundGateway.createRefund(
                OPERATION_ID, INTENT_ID, AMOUNT, CURRENCY))
                .thenReturn(result);

        when(finalizationService.finalizeRefund(OPERATION_ID, result))
                .thenReturn(finalized);

        assertSame(finalized,
                service.executeReservedRefund(OPERATION_ID));

        var order = inOrder(
                mongoTemplate, reconciliationTransactionService, checkoutGateway,
                refundGateway, finalizationService);

        order.verify(reconciliationTransactionService)
                .recoverExpiredPaymentRefund(PAYMENT_ID);

        order.verify(mongoTemplate).findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(RefundOperation.class));

        order.verify(reconciliationTransactionService)
                .validateClaimedExpiredRefund(OPERATION_ID, PAYMENT_ID);

        order.verify(checkoutGateway).retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY);

        order.verify(refundGateway).createRefund(
                OPERATION_ID, INTENT_ID, AMOUNT, CURRENCY);

        order.verify(finalizationService)
                .finalizeRefund(OPERATION_ID, result);

        verify(finalizationService, never())
                .markRequiresReconciliation(anyString());
    }

    @Test
    void externalRefundHistoryPreventsGatewaySubmission() {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenThrow(new IllegalStateException(
                        "External Stripe refund history requires manual reconciliation."));

        assertExecutionBlocked();
    }

    @Test
    void gatewayVerificationFailurePreservesReservation() {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenThrow(new IllegalStateException(
                        "Unable to verify Stripe payment"));

        assertExecutionBlocked();
    }

    @Test
    void unverifiedPaymentPreventsRefundSubmission() {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenReturn(Optional.empty());

        assertExecutionBlocked();
    }

    @Test
    void nullVerificationResultPreventsRefundSubmission() {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenReturn(null);

        assertExecutionBlocked();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "paymentId", "sessionId", "paymentIntentId",
            "amount", "currency"
    })
    void mismatchedStripeIdentityPreventsRefundSubmission(String field) {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        VerifiedCheckoutPayment mismatched =
                new VerifiedCheckoutPayment(
                        field.equals("sessionId")
                                ? "cs_test_other" : SESSION_ID,
                        field.equals("paymentId")
                                ? "pay_other" : PAYMENT_ID,
                        field.equals("paymentIntentId")
                                ? "pi_other123" : INTENT_ID,
                        field.equals("amount")
                                ? new BigDecimal("200.00") : AMOUNT,
                        field.equals("currency")
                                ? "EUR" : CURRENCY);

        when(checkoutGateway.retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, CURRENCY))
                .thenReturn(Optional.of(mismatched));

        assertExecutionBlocked();
    }

    @Test
    void ordinaryRefundRetainsExistingExecutionFlow() {

        prepareReservation("ordinary-refund-123");

        RefundResult result = mock(RefundResult.class);
        RefundOperation finalized = mock(RefundOperation.class);

        when(refundGateway.createRefund(
                OPERATION_ID, INTENT_ID, AMOUNT, CURRENCY))
                .thenReturn(result);

        when(finalizationService.finalizeRefund(OPERATION_ID, result))
                .thenReturn(finalized);

        assertSame(finalized,
                service.executeReservedRefund(OPERATION_ID));

        verifyNoInteractions(checkoutGateway, reconciliationTransactionService);

        verify(refundGateway).createRefund(
                OPERATION_ID, INTENT_ID, AMOUNT, CURRENCY);
    }

    @Test
    void lostAtomicClaimPreventsDuplicateExecution() {

        prepareReservation(EXPIRED_KEY);

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(RefundOperation.class)))
                .thenReturn(null);

        when(refundRepository.findById(OPERATION_ID))
                .thenReturn(Optional.of(pending), Optional.of(claimed));

        assertSame(claimed,
                service.executeReservedRefund(OPERATION_ID));

        verifyNoInteractions(
                checkoutGateway, refundGateway, finalizationService);
    }

    @Test
    void processingOperationIsNotAutomaticallyReplayed() {

        prepareReservation(EXPIRED_KEY);

        when(refundRepository.findById(OPERATION_ID))
                .thenReturn(Optional.of(claimed));

        assertSame(claimed,
                service.executeReservedRefund(OPERATION_ID));

        verifyNoInteractions(
                checkoutGateway, refundGateway, finalizationService);

        verify(mongoTemplate, never()).findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(RefundOperation.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Booking payment reconciliation is disabled",
            "Booking is not expired",
            "Invalid expired payment refund reservation",
            "Claimed refund validation requires a MongoDB transaction"
    })
    void rejectedTransactionGuardPreventsGatewaySubmission(String message) {

        prepareReservation(EXPIRED_KEY);
        expectReconciliation();

        doThrow(new IllegalStateException(message))
                .when(reconciliationTransactionService)
                .validateClaimedExpiredRefund(OPERATION_ID, PAYMENT_ID);

        assertExecutionBlocked();

        verify(reconciliationTransactionService)
                .validateClaimedExpiredRefund(OPERATION_ID, PAYMENT_ID);

        verifyNoInteractions(checkoutGateway);
    }

    /**
     * Verifies that an invalid expired refund cannot be claimed.
     */
    private void assertPreClaimRejected() {

        assertThrows(IllegalStateException.class,
                () -> service.executeReservedRefund(OPERATION_ID));

        verify(mongoTemplate, never()).findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(RefundOperation.class));

        verify(reconciliationTransactionService, never())
                .validateClaimedExpiredRefund(anyString(), anyString());

        verifyNoInteractions(
                checkoutGateway, refundGateway, finalizationService);
    }

    @Test
    void disabledRecoveryPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenThrow(new IllegalStateException(
                        "Booking payment reconciliation is disabled"));

        assertPreClaimRejected();
    }

    @Test
    void ineligibleBookingPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenThrow(new IllegalStateException(
                        "Booking is not eligible for expired payment refund"));

        assertPreClaimRejected();
    }

    @Test
    void missingRecoveryOperationPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenReturn(null);

        assertPreClaimRejected();
    }

    @Test
    void mismatchedRecoveryOperationIdPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        RefundOperation eligible =
                operation(EXPIRED_KEY, RefundStatus.PENDING);

        when(eligible.getId()).thenReturn("different-refund");

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenReturn(eligible);

        assertPreClaimRejected();
    }

    @Test
    void mismatchedRecoveryPaymentIdPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        RefundOperation eligible =
                operation(EXPIRED_KEY, RefundStatus.PENDING);

        when(eligible.getPaymentId()).thenReturn("different-payment");

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenReturn(eligible);

        assertPreClaimRejected();
    }

    @Test
    void mismatchedRecoveryKeyPreventsRefundClaim() {

        prepareReservation(EXPIRED_KEY);

        RefundOperation eligible =
                operation("different-key", RefundStatus.PENDING);

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenReturn(eligible);

        assertPreClaimRejected();
    }

    @Test
    void concurrentRecoveryClaimPreventsDuplicateExecution() {

        prepareReservation(EXPIRED_KEY);

        when(reconciliationTransactionService
                .recoverExpiredPaymentRefund(PAYMENT_ID))
                .thenReturn(claimed);

        assertPreClaimRejected();
    }
}