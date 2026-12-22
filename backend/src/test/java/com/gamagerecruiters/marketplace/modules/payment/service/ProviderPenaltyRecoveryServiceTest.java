package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;

class ProviderPenaltyRecoveryServiceTest {

    private static final String PROVIDER = "provider-1";
    private static final String CURRENCY = "LKR";

    private ProviderEarningsStateRepository stateRepository;
    private EarningsLedgerRepository ledgerRepository;
    private EarningsLedgerTransactionService ledgerTransactionService;
    private BookingEarningsEligibilityService eligibilityService;
    private PlatformTransactionManager transactionManager;

    private ProviderPenaltyRecoveryService service;
    private ProviderEarningsState state;

    @BeforeEach
    void setUp() {
        stateRepository = mock(ProviderEarningsStateRepository.class);
        ledgerRepository = mock(EarningsLedgerRepository.class);
        ledgerTransactionService = mock(EarningsLedgerTransactionService.class);
        eligibilityService = mock(BookingEarningsEligibilityService.class);
        transactionManager = mock(PlatformTransactionManager.class);

        when(transactionManager.getTransaction(any()))
                .thenAnswer(invocation -> new SimpleTransactionStatus());

        service = new ProviderPenaltyRecoveryService(
                stateRepository,
                ledgerRepository,
                ledgerTransactionService,
                eligibilityService,
                transactionManager);

        state = new ProviderEarningsState(PROVIDER, CURRENCY);
        state.setAvailable(new BigDecimal("5000.00"));
        state.setOutstandingPenalty(new BigDecimal("3000.00"));
        state.setLastSequenceNumber(10L);

        when(stateRepository.findById(state.getId()))
                .thenReturn(Optional.of(state));

        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(List.of(entry("booking-1", "payment-1")));

        when(eligibilityService.calculateEligibleAvailable(
                eq(PROVIDER), eq(CURRENCY),
                anyString(), anyString(),
                anyList(), any(), any()))
                .thenReturn(new BigDecimal("5000.00"));

        when(ledgerTransactionService.appendAtomically(any()))
                .thenAnswer(invocation -> {
                    EarningsLedgerEntry event = invocation.getArgument(0);

                    state.applyEvent(event);

                    long sequence = state.getLastSequenceNumber() + 1L;

                    state.setLastSequenceNumber(sequence);
                    event.setSequenceNumber(sequence);

                    return event;
                });
    }

    @Test
    void recoversFullOutstandingPenalty() {
        var result = recover();

        assertResult("3000.00", "0", result);
        assertMoney("2000.00", state.getAvailable());

        verify(transactionManager).commit(any());
    }

    @Test
    void recoversOnlyEligibleAvailableEarnings() {
        eligible("1000.00");

        assertResult("1000.00", "2000.00", recover());
        assertMoney("4000.00", state.getAvailable());
    }

    @Test
    void limitsRecoveryToProviderAvailableBalance() {
        state.setAvailable(new BigDecimal("750.00"));

        assertResult("750.00", "2250.00", recover());
        assertMoney("0", state.getAvailable());
    }

    @Test
    void returnsZeroWhenNoPenaltyExists() {
        state.setOutstandingPenalty(BigDecimal.ZERO);

        assertResult("0", "0", recover());

        verifyNoInteractions(
                eligibilityService,
                ledgerTransactionService);
    }

    @Test
    void preservesPenaltyWhenNoAvailableBalanceExists() {
        state.setAvailable(BigDecimal.ZERO);

        assertResult("0", "3000.00", recover());

        verifyNoInteractions(
                eligibilityService,
                ledgerTransactionService);
    }

    @Test
    void preservesPenaltyWhenEarningsAreIneligible() {
        eligible("0");

        assertResult("0", "3000.00", recover());

        verifyNoInteractions(ledgerTransactionService);
    }

    @Test
    void returnsZeroForProviderWithoutFinancialHistory() {
        when(stateRepository.findById(state.getId()))
                .thenReturn(Optional.empty());

        assertResult("0", "0", recover());

        verifyNoInteractions(ledgerTransactionService);
    }

    @Test
    void rejectsMissingStateWhenLedgerExists() {
        when(stateRepository.findById(state.getId()))
                .thenReturn(Optional.empty());

        when(ledgerRepository.existsByProviderIdAndCurrency(
                PROVIDER, CURRENCY))
                .thenReturn(true);

        assertThrows(IllegalStateException.class, this::recover);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsMissingFinancialHistory() {
        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::recover);

        verifyNoInteractions(ledgerTransactionService);
    }

    @Test
    void rejectsEmptyFinancialHistory() {
        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(List.of());

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void rejectsStateOwnershipMismatch() {
        state.setProviderId("different-provider");

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void rejectsStateCurrencyMismatch() {
        state.setCurrency("USD");

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void rejectsLedgerOwnershipMismatch() {
        EarningsLedgerEntry event = entry("booking-1", "payment-1");

        event.setProviderId("different-provider");

        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(List.of(event));

        assertThrows(IllegalStateException.class, this::recover);

        verifyNoInteractions(ledgerTransactionService);
    }

    @Test
    void excludesForeignCurrencyEarnings() {
        EarningsLedgerEntry event = entry("booking-1", "payment-1");

        event.setCurrency("USD");

        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(List.of(event));

        assertResult("0", "3000.00", recover());

        verifyNoInteractions(ledgerTransactionService);
    }

    @Test
    void rejectsNegativeEligibleEarnings() {
        eligible("-1.00");

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void rejectsInvalidEligibleMoneyPrecision() {
        eligible("100.001");

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void rejectsMissingEligibleAmount() {
        when(eligibilityService.calculateEligibleAvailable(
                eq(PROVIDER), eq(CURRENCY),
                anyString(), anyString(),
                anyList(), any(), any()))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test
    void recoversAcrossMultipleEligibleBookings() {
        when(ledgerRepository
                .findByProviderIdOrderByCreatedAtDesc(PROVIDER))
                .thenReturn(List.of(
                        entry("booking-2", "payment-2"),
                        entry("booking-1", "payment-1")));

        eligible("2000.00");

        assertResult("3000.00", "0", recover());

        ArgumentCaptor<EarningsLedgerEntry> captor = ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(ledgerTransactionService, times(2))
                .appendAtomically(captor.capture());

        List<EarningsLedgerEntry> events = captor.getAllValues();

        assertEquals("booking-1", events.get(0).getBookingId());
        assertEquals("booking-2", events.get(1).getBookingId());

        assertMoney("2000.00", events.get(0).getAmount());
        assertMoney("1000.00", events.get(1).getAmount());

        assertEquals(11L, events.get(0).getSequenceNumber());
        assertEquals(12L, events.get(1).getSequenceNumber());

        assertNotEquals(
                events.get(0).getEventKey(),
                events.get(1).getEventKey());
    }

    @Test
    void recordsRecoveryWithCorrectFinancialIdentity() {
        recover();

        ArgumentCaptor<EarningsLedgerEntry> captor = ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(ledgerTransactionService)
                .appendAtomically(captor.capture());

        EarningsLedgerEntry event = captor.getValue();

        assertEquals(PROVIDER, event.getProviderId());
        assertEquals(CURRENCY, event.getCurrency());
        assertEquals("booking-1", event.getBookingId());
        assertEquals("payment-1", event.getPaymentId());

        assertEquals(
                EarningsLedgerEventType.PENALTY_RECOVERED,
                event.getEventType());

        assertEquals(
                "penalty-recovery:10:provider-1:LKR:11",
                event.getEventKey());

        assertNotNull(event.getCreatedAt());
        assertMoney("3000.00", event.getAmount());
    }

    @Test
    void repeatedRecoveryDoesNotRecoverSettledPenaltyAgain() {
        assertResult("3000.00", "0", recover());
        assertResult("0", "0", recover());

        verify(ledgerTransactionService, times(1))
                .appendAtomically(any());
    }

    @Test
    void doesNotModifyCompletedPayouts() {
        state.setPaidOut(new BigDecimal("9000.00"));

        recover();

        assertMoney("9000.00", state.getPaidOut());
    }

    @Test
    void doesNotModifyReservedFunds() {
        state.setPayoutReserved(new BigDecimal("2000.00"));
        state.setRefundReserved(new BigDecimal("1000.00"));

        recover();

        assertMoney("2000.00", state.getPayoutReserved());
        assertMoney("1000.00", state.getRefundReserved());
    }

    @Test
    void rollsBackWhenLedgerPersistenceFails() {
        doThrow(new IllegalStateException(
                "Ledger persistence failed"))
                .when(ledgerTransactionService).appendAtomically(any());

        assertThrows(IllegalStateException.class, this::recover);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void rejectsMissingPersistedLedgerEvent() {
        doReturn(null).when(ledgerTransactionService).appendAtomically(any());

        assertThrows(IllegalStateException.class, this::recover);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsUnexpectedPersistedSequence() {
        doAnswer(invocation -> {
                    EarningsLedgerEntry event = invocation.getArgument(0);

                    event.setSequenceNumber(99L);
                    return event;
                }).when(ledgerTransactionService).appendAtomically(any());

        assertThrows(IllegalStateException.class, this::recover);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsUnexpectedPersistedAmount() {
        doAnswer(invocation -> {
                    EarningsLedgerEntry event = invocation.getArgument(0);

                    event.setSequenceNumber(11L);
                    event.setAmount(new BigDecimal("1.00"));

                    return event;
                }).when(ledgerTransactionService).appendAtomically(any());

        assertThrows(IllegalStateException.class, this::recover);

        verify(transactionManager).rollback(any());
    }

    @Test
    void rejectsBlankProviderId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.recoverOutstandingPenalty(" "));

        verifyNoInteractions(transactionManager);
    }

    @Test
    void rejectsNullProviderId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.recoverOutstandingPenalty(null));
    }

    @Test
    void rejectsNonNormalizedProviderId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.recoverOutstandingPenalty(
                        " provider-1 "));
    }

    private ProviderPenaltyRecoveryService.RecoveryResult recover() {
        return service.recoverOutstandingPenalty(PROVIDER);
    }

    private void eligible(String amount) {
        when(eligibilityService.calculateEligibleAvailable(
                eq(PROVIDER), eq(CURRENCY),
                anyString(), anyString(),
                anyList(), any(), any()))
                .thenReturn(new BigDecimal(amount));
    }

    private EarningsLedgerEntry entry(
            String bookingId,
            String paymentId) {

        EarningsLedgerEntry event = new EarningsLedgerEntry();

        event.setEventKey("earning-pending:" + paymentId);
        event.setBookingId(bookingId);
        event.setPaymentId(paymentId);
        event.setProviderId(PROVIDER);
        event.setCurrency(CURRENCY);
        event.setEventType(EarningsLedgerEventType.EARNING_PENDING);
        event.setAmount(new BigDecimal("5000.00"));
        event.setSequenceNumber(1L);
        event.setCreatedAt(
                Instant.parse("2026-11-20T10:00:00Z"));

        return event;
    }

    private void assertResult(
            String recovered,
            String remaining,
            ProviderPenaltyRecoveryService.RecoveryResult result) {

        assertMoney(recovered, result.recoveredAmount());
        assertMoney(remaining, result.remainingPenalty());
        assertEquals(CURRENCY, result.currency());
    }

    private void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}