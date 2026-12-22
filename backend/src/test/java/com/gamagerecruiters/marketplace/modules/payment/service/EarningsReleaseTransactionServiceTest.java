package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import com.mongodb.client.result.UpdateResult;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;

import static com.gamagerecruiters.marketplace.modules.payment.service.EarningsReleaseTransactionService.ReleaseResult.*;

class EarningsReleaseTransactionServiceTest {

    private static final String PAYMENT = "payment-1";
    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "customer-1";
    private static final String PROVIDER = "provider-1";

    private PaymentPersistenceService paymentPersistenceService;
    private BookingFacade bookingFacade;
    private CompletionLookup completionLookup;
    private BookingCancellationEligibilityService cancellationEligibilityService;
    private DisputePayoutHoldRepository holdRepository;
    private EarningsLedgerRepository ledgerRepository;
    private EarningsLedgerTransactionService ledgerTransactionService;
    private MongoTemplate mongoTemplate;
    private MongoDatabaseFactory databaseFactory;
    private PlatformTransactionManager transactionManager;

    private EarningsReleaseTransactionService service;
    private Payment payment;
    private Instant now;

    @BeforeEach
    void setUp() {

        now = Instant.now();

        paymentPersistenceService = mock(PaymentPersistenceService.class);
        bookingFacade = mock(BookingFacade.class);
        completionLookup = mock(CompletionLookup.class);
        cancellationEligibilityService =
                mock(BookingCancellationEligibilityService.class);
        holdRepository = mock(DisputePayoutHoldRepository.class);
        ledgerRepository = mock(EarningsLedgerRepository.class);
        ledgerTransactionService = mock(EarningsLedgerTransactionService.class);
        mongoTemplate = mock(MongoTemplate.class);
        databaseFactory = mock(MongoDatabaseFactory.class);
        transactionManager = mock(PlatformTransactionManager.class);

        when(mongoTemplate.getMongoDatabaseFactory())
                .thenReturn(databaseFactory);

        when(transactionManager.getTransaction(any()))
                .thenAnswer(invocation -> {

                    TransactionSynchronizationManager
                            .setActualTransactionActive(true);

                    TransactionSynchronizationManager.bindResource(
                            databaseFactory, new Object());

                    return new SimpleTransactionStatus();
                });

        doAnswer(invocation -> {
            clearTransactionContext();
            return null;
        }).when(transactionManager).commit(any());

        doAnswer(invocation -> {
            clearTransactionContext();
            return null;
        }).when(transactionManager).rollback(any());

        service = new EarningsReleaseTransactionService(
                paymentPersistenceService,
                bookingFacade,
                completionLookup,
                holdRepository,
                ledgerRepository,
                new EarningsBalanceCalculator(),
                ledgerTransactionService,
                mongoTemplate,
                transactionManager,
                cancellationEligibilityService);

        payment = new Payment();

        payment.setId(PAYMENT);
        payment.setBookingId(BOOKING);
        payment.setCustomerId(CUSTOMER);
        payment.setCurrency("LKR");
        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setAmount(new BigDecimal("10000.00"));
        payment.setCommissionAmount(new BigDecimal("1000.00"));
        payment.setRefundedAmount(new BigDecimal("0.00"));
        payment.setGatewayPaymentIntentId("pi_verified");
        payment.setPaidAt(now.minus(120, ChronoUnit.HOURS));

        when(paymentPersistenceService.findPaymentById(PAYMENT))
                .thenReturn(Optional.of(payment));

        bookingStatus(BookingStatus.COMPLETED);

        when(completionLookup.findConfirmedAt(BOOKING))
                .thenReturn(Optional.of(
                        now.minus(80, ChronoUnit.HOURS)));

        when(holdRepository.findByBookingId(BOOKING))
                .thenReturn(List.of());

        history(recognition("9000.00"));

        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        when(ledgerTransactionService.appendAtomically(any()))
                .thenAnswer(invocation -> {

                    EarningsLedgerEntry entry = invocation.getArgument(0);

                    entry.setSequenceNumber(10L);

                    return entry;
                });
    }

    @AfterEach
    void tearDown() {
        clearTransactionContext();
    }

    @Test
    void releasesMaturedPendingEarnings() {

        assertEquals(RELEASED, release());

        ArgumentCaptor<EarningsLedgerEntry> captor = ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(ledgerTransactionService)
                .appendAtomically(captor.capture());

        EarningsLedgerEntry event = captor.getValue();

        assertEquals("earning-available:" + PAYMENT,
                event.getEventKey());

        assertEquals(PAYMENT, event.getPaymentId());
        assertEquals(BOOKING, event.getBookingId());
        assertEquals(PROVIDER, event.getProviderId());
        assertEquals("LKR", event.getCurrency());

        assertEquals(EarningsLedgerEventType.EARNING_AVAILABLE,
                event.getEventType());

        assertMoney("9000.00", event.getAmount());

        verify(transactionManager).commit(any());
    }

    @Test
    void claimsPaymentBeforeAppendingRelease() {

        assertEquals(RELEASED, release());

        var order = inOrder(
                mongoTemplate, ledgerTransactionService);

        order.verify(mongoTemplate).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class));

        order.verify(ledgerTransactionService)
                .appendAtomically(any());
    }

    @Test
    void doesNotReleaseBeforeMaturity() {

        when(completionLookup.findConfirmedAt(BOOKING))
                .thenReturn(Optional.of(
                        now.minus(71, ChronoUnit.HOURS)));

        assertEquals(NOT_MATURED, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseWithoutConfirmedCompletion() {

        when(completionLookup.findConfirmedAt(BOOKING))
                .thenReturn(Optional.empty());

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void rejectsFutureCompletionTimestamp() {

        when(completionLookup.findConfirmedAt(BOOKING))
                .thenReturn(Optional.of(
                        now.plus(1, ChronoUnit.HOURS)));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsCompletionBeforePaymentCapture() {

        when(completionLookup.findConfirmedAt(BOOKING))
                .thenReturn(Optional.of(
                        now.minus(130, ChronoUnit.HOURS)));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseIncompleteBooking() {

        bookingStatus(BookingStatus.CONFIRMED);

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseDisputedBooking() {

        bookingStatus(BookingStatus.DISPUTED);

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseRefundPendingPayment() {

        payment.setStatus(PaymentStatus.REFUND_PENDING);

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseFullyRefundedPayment() {

        payment.setStatus(PaymentStatus.REFUNDED);

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseInitiatedPayment() {

        payment.setStatus(PaymentStatus.INITIATED);

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseWithActiveRefundReservation() {

        payment.setRefundReservationToken("refund-operation");

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseWithActiveCheckoutReservation() {

        payment.setCheckoutReservationToken("checkout-operation");

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseUnsupportedCurrency() {

        payment.setCurrency("USD");

        assertEquals(NOT_ELIGIBLE, release());

        verifyNoRelease();
    }

    @Test
    void rejectsMissingPaymentCaptureTimestamp() {

        payment.setPaidAt(null);

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsMissingGatewayCaptureReference() {

        payment.setGatewayPaymentIntentId(null);

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsPaymentOwnershipMismatch() {

        payment.setCustomerId("different-customer");

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void returnsNotRecognizedForEmptyLedger() {

        history();

        assertEquals(NOT_RECOGNIZED, release());

        verifyNoRelease();
    }

    @Test
    void doesNotReleaseAlreadyReleasedEarnings() {

        history(
                recognition("9000.00"),
                event(
                        "earning-available:" + PAYMENT,
                        EarningsLedgerEventType.EARNING_AVAILABLE,
                        "9000.00",
                        2L));

        assertEquals(ALREADY_RELEASED, release());

        verifyNoRelease();
    }

    @Test
    void rejectsIncompleteExistingRelease() {

        history(
                recognition("9000.00"),
                event(
                        "earning-available:" + PAYMENT,
                        EarningsLedgerEventType.EARNING_AVAILABLE,
                        "4000.00",
                        2L));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void releasesRefundAdjustedPendingEarnings() {

        payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        payment.setRefundedAmount(new BigDecimal("5000.00"));

        history(recognition("4500.00"));

        assertEquals(RELEASED, release());

        ArgumentCaptor<EarningsLedgerEntry> captor = ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(ledgerTransactionService)
                .appendAtomically(captor.capture());

        assertMoney("4500.00", captor.getValue().getAmount());
    }

    @Test
    void rejectsPendingAmountAboveRefundAdjustedEntitlement() {

        payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        payment.setRefundedAmount(new BigDecimal("5000.00"));

        history(recognition("9000.00"));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsInvalidCommissionSnapshot() {

        payment.setCommissionAmount(new BigDecimal("11000.00"));

        assertThrows(IllegalArgumentException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsDuplicateRecognitionEvents() {

        history(
                recognition("9000.00"),
                event(
                        "earning-pending:" + PAYMENT,
                        EarningsLedgerEventType.EARNING_PENDING,
                        "9000.00",
                        2L));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsForeignProviderLedgerEntry() {

        EarningsLedgerEntry entry = recognition("9000.00");

        entry.setProviderId("different-provider");

        history(entry);

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsConcurrentPaymentChange() {

        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class)))
                .thenReturn(
                        UpdateResult.acknowledged(0, 0L, null));

        assertThrows(IllegalStateException.class, this::release);

        verifyNoInteractions(ledgerTransactionService);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rollsBackWhenLedgerAppendFails() {

        doThrow(new IllegalStateException("Ledger write failed"))
                .when(ledgerTransactionService)
                .appendAtomically(any());

        assertThrows(IllegalStateException.class, this::release);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void rejectsMissingCommittedReleaseSequence() {

        doAnswer(invocation -> invocation.getArgument(0))
                .when(ledgerTransactionService)
                .appendAtomically(any());

        assertThrows(IllegalStateException.class, this::release);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsMissingPayment() {

        when(paymentPersistenceService.findPaymentById(PAYMENT))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, this::release);

        verifyNoRelease();
    }

    @Test
    void rejectsInvalidPaymentIdentifiers() {

        assertThrows(IllegalArgumentException.class,
                () -> service.releaseMaturedEarnings(null));

        assertThrows(IllegalArgumentException.class,
                () -> service.releaseMaturedEarnings(" "));

        assertThrows(IllegalArgumentException.class,
                () -> service.releaseMaturedEarnings(" payment-1 "));

        verifyNoInteractions(transactionManager);
    }

    @Test
    void rejectsInvocationInsideExistingTransaction() {

        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class, this::release);

        verifyNoInteractions(transactionManager);
    }

    @Test
    void releasesMaturedZeroRefundCancellationEarnings() {
        bookingStatus(BookingStatus.CANCELLED_BY_CUSTOMER);

        when(cancellationEligibilityService.evaluate(
                eq(BOOKING), eq(PAYMENT), eq(CUSTOMER),
                eq(PROVIDER), eq("LKR"), any(),
                any(), any(), any(), any()))
                .thenReturn(Optional.of(
                        new BookingCancellationEligibilityService
                                .CancellationEligibility(
                                        now.minus(1, ChronoUnit.HOURS),
                                        new BigDecimal("9000.00"))));

        assertEquals(
                EarningsReleaseTransactionService.ReleaseResult.RELEASED,
                release());

        verify(ledgerTransactionService).appendAtomically(any());
        verifyNoInteractions(completionLookup);
    }

    @Test
    void excludesCancellationBeforeSettlementMaturity() {
        bookingStatus(BookingStatus.CANCELLED_BY_CUSTOMER);

        when(cancellationEligibilityService.evaluate(
                eq(BOOKING), eq(PAYMENT), eq(CUSTOMER),
                eq(PROVIDER), eq("LKR"), any(),
                any(), any(), any(), any()))
                .thenReturn(Optional.of(
                        new BookingCancellationEligibilityService
                                .CancellationEligibility(
                                        now.plus(24, ChronoUnit.HOURS),
                                        new BigDecimal("9000.00"))));

        assertEquals(
                EarningsReleaseTransactionService.ReleaseResult.NOT_MATURED,
                release());

        verifyNoRelease();
    }

    @Test
    void excludesCancellationWithoutCompletedSettlement() {
        bookingStatus(BookingStatus.CANCELLED_BY_CUSTOMER);

        assertEquals(
                EarningsReleaseTransactionService.ReleaseResult.NOT_ELIGIBLE,
                release());

        verifyNoRelease();
    }

    @Test
    void releasesMaturedPartialRefundCancellationEarnings() {
        bookingStatus(BookingStatus.CANCELLED_BY_CUSTOMER);

        payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        payment.setRefundedAmount(new BigDecimal("5000.00"));

        history(recognition("4500.00"));

        when(cancellationEligibilityService.evaluate(
                eq(BOOKING), eq(PAYMENT), eq(CUSTOMER),
                eq(PROVIDER), eq("LKR"),
                eq(PaymentStatus.PARTIALLY_REFUNDED),
                eq(new BigDecimal("10000.00")),
                eq(new BigDecimal("1000.00")),
                eq(new BigDecimal("5000.00")),
                any()))
                .thenReturn(Optional.of(
                        new BookingCancellationEligibilityService
                                .CancellationEligibility(
                                        now.minus(1, ChronoUnit.HOURS),
                                        new BigDecimal("4500.00"))));

        assertEquals(RELEASED, release());

        ArgumentCaptor<EarningsLedgerEntry> captor =
                ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(ledgerTransactionService)
                .appendAtomically(captor.capture());

        assertEquals(
                EarningsLedgerEventType.EARNING_AVAILABLE,
                captor.getValue().getEventType());

        assertMoney("4500.00", captor.getValue().getAmount());

        verifyNoInteractions(completionLookup);
    }

    private EarningsReleaseTransactionService.ReleaseResult release() {
        return service.releaseMaturedEarnings(PAYMENT);
    }

    private void bookingStatus(BookingStatus status) {

        when(bookingFacade.getBookingParticipants(BOOKING))
                .thenReturn(new BookingParticipants(
                        BOOKING,
                        null,
                        "listing-1",
                        CUSTOMER,
                        PROVIDER,
                        status,
                        now.minus(100, ChronoUnit.HOURS),
                        now.minus(90, ChronoUnit.HOURS)));
    }

    private void history(EarningsLedgerEntry... entries) {

        when(ledgerRepository
                .findByPaymentIdOrderByCreatedAtDesc(PAYMENT))
                .thenReturn(List.of(entries));
    }

    private EarningsLedgerEntry recognition(String amount) {

        return event(
                "earning-pending:" + PAYMENT,
                EarningsLedgerEventType.EARNING_PENDING,
                amount,
                1L);
    }

    private EarningsLedgerEntry event(
            String key,
            EarningsLedgerEventType type,
            String amount,
            long sequence) {

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey(key);
        entry.setPaymentId(PAYMENT);
        entry.setBookingId(BOOKING);
        entry.setProviderId(PROVIDER);
        entry.setCurrency("LKR");
        entry.setEventType(type);
        entry.setAmount(new BigDecimal(amount));
        entry.setSequenceNumber(sequence);
        entry.setCreatedAt(now.minus(79, ChronoUnit.HOURS));

        return entry;
    }

    private void verifyNoRelease() {

        verifyNoInteractions(ledgerTransactionService);

        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Payment.class));
    }

    private static void assertMoney(
            String expected, BigDecimal actual) {

        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    private void clearTransactionContext() {

        if (databaseFactory != null
                && TransactionSynchronizationManager
                        .hasResource(databaseFactory)) {

            TransactionSynchronizationManager
                    .unbindResource(databaseFactory);
        }

        TransactionSynchronizationManager
                .setActualTransactionActive(false);
    }
}