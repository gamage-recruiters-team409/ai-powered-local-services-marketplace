package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

/**
 * Verifies provider cancellation penalty assessment and ledger delegation.
 */
class ProviderPenaltyAssessmentServiceTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String PAYMENT_ID = "payment-001";
    private static final String PROVIDER_ID = "provider-001";

    private BookingCancellationSettlementRepository settlementRepository;
    private EarningsLedgerService earningsLedgerService;
    private ProviderPenaltyAssessmentService service;

    @BeforeEach
    void setUp() {
        settlementRepository = mock(
                BookingCancellationSettlementRepository.class);

        earningsLedgerService = mock(EarningsLedgerService.class);

        service = new ProviderPenaltyAssessmentService(
                settlementRepository,
                earningsLedgerService);
    }

    @AfterEach
    void clearTransactionContext() {
        TransactionSynchronizationManager
                .setActualTransactionActive(false);
    }

    @Test
    void rejectsMissingSettlementRepository() {
        assertThrows(NullPointerException.class,
                () -> new ProviderPenaltyAssessmentService(
                        null, earningsLedgerService));
    }

    @Test
    void rejectsMissingLedgerService() {
        assertThrows(NullPointerException.class,
                () -> new ProviderPenaltyAssessmentService(
                        settlementRepository, null));
    }

    @Test
    void rejectsNullBookingId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.assessPenalty(null));

        verifyNoInteractions(
                settlementRepository, earningsLedgerService);
    }

    @Test
    void rejectsBlankBookingId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.assessPenalty("   "));

        verifyNoInteractions(
                settlementRepository, earningsLedgerService);
    }

    @Test
    void rejectsActiveTransaction() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(
                settlementRepository, earningsLedgerService);
    }

    @Test
    void rejectsMissingSettlement() {
        when(settlementRepository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void rejectsInvalidFinancialSnapshot() {
        BookingCancellationSettlement settlement = mock(BookingCancellationSettlement.class);

        when(settlementRepository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement));

        doThrow(new IllegalStateException("Invalid snapshot"))
                .when(settlement).validateFinancialSnapshot();

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void rejectsMismatchedBookingIdentity() {
        BookingCancellationSettlement settlement = settlementWithPenalty("3000.00");

        when(settlement.getBookingId())
                .thenReturn("another-booking");

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void rejectsNullPenaltyAmount() {
        BookingCancellationSettlement settlement = settlementWithPenalty("3000.00");

        when(settlement.getPenaltyAmount()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void rejectsNegativePenaltyAmount() {
        settlementWithPenalty("-100.00");

        assertThrows(IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID));

        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void zeroPenaltyDoesNotCreateLedgerEvent() {
        BookingCancellationSettlement settlement = settlementWithPenalty("0.00");

        assertTrue(service.assessPenalty(BOOKING_ID).isEmpty());

        verify(settlement).validateFinancialSnapshot();
        verifyNoInteractions(earningsLedgerService);
    }

    @Test
    void createsPenaltyAssessmentUsingPersistedFinancialSnapshot() {
        BookingCancellationSettlement settlement = settlementWithPenalty("3000.00");

        when(earningsLedgerService.appendEvent(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        EarningsLedgerEntry result = service.assessPenalty(BOOKING_ID).orElseThrow();

        assertEquals("cancellation-penalty:" + BOOKING_ID,
                result.getEventKey());

        assertEquals(BOOKING_ID, result.getBookingId());
        assertEquals(PAYMENT_ID, result.getPaymentId());
        assertEquals(PROVIDER_ID, result.getProviderId());
        assertEquals("LKR", result.getCurrency());

        assertEquals(EarningsLedgerEventType.PENALTY_ASSESSED,
                result.getEventType());

        assertEquals(0, result.getAmount()
                .compareTo(new BigDecimal("3000.00")));

        assertNotNull(result.getCreatedAt());
        assertNull(result.getId());
        assertNull(result.getSequenceNumber());

        verify(settlement).validateFinancialSnapshot();
        verify(earningsLedgerService).appendEvent(result);
    }

    @Test
    void normalizesBookingIdBeforeRetrieval() {
        settlementWithPenalty("3000.00");

        when(earningsLedgerService.appendEvent(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        EarningsLedgerEntry result = service.assessPenalty("  " + BOOKING_ID + "  ")
                .orElseThrow();

        assertEquals(BOOKING_ID, result.getBookingId());

        verify(settlementRepository).findById(BOOKING_ID);
    }

    @Test
    void repeatedAssessmentUsesSameFinancialIdentityAndEventKey() {
        settlementWithPenalty("3000.00");

        EarningsLedgerEntry committed = new EarningsLedgerEntry();

        when(earningsLedgerService.appendEvent(any()))
                .thenReturn(committed);

        assertSame(committed,
                service.assessPenalty(BOOKING_ID).orElseThrow());

        assertSame(committed,
                service.assessPenalty(BOOKING_ID).orElseThrow());

        ArgumentCaptor<EarningsLedgerEntry> captor = ArgumentCaptor.forClass(EarningsLedgerEntry.class);

        verify(earningsLedgerService, times(2))
                .appendEvent(captor.capture());

        EarningsLedgerEntry first = captor.getAllValues().get(0);
        EarningsLedgerEntry second = captor.getAllValues().get(1);

        assertNotSame(first, second);

        assertEquals(first.getEventKey(), second.getEventKey());
        assertEquals(first.getBookingId(), second.getBookingId());
        assertEquals(first.getPaymentId(), second.getPaymentId());
        assertEquals(first.getProviderId(), second.getProviderId());
        assertEquals(first.getCurrency(), second.getCurrency());
        assertEquals(first.getEventType(), second.getEventType());

        assertEquals(0, first.getAmount()
                .compareTo(second.getAmount()));
    }

    @Test
    void propagatesLedgerPersistenceFailure() {
        settlementWithPenalty("3000.00");

        IllegalStateException failure = new IllegalStateException("Ledger persistence failed");

        when(earningsLedgerService.appendEvent(any()))
                .thenThrow(failure);

        assertSame(failure, assertThrows(
                IllegalStateException.class,
                () -> service.assessPenalty(BOOKING_ID)));

        verify(earningsLedgerService, times(1)).appendEvent(any());
    }

    private BookingCancellationSettlement settlementWithPenalty(
            String amount) {

        BookingCancellationSettlement settlement = mock(BookingCancellationSettlement.class);

        when(settlement.getBookingId()).thenReturn(BOOKING_ID);
        when(settlement.getPaymentId()).thenReturn(PAYMENT_ID);
        when(settlement.getProviderId()).thenReturn(PROVIDER_ID);
        when(settlement.getCurrency()).thenReturn("LKR");

        when(settlement.getPenaltyAmount())
                .thenReturn(new BigDecimal(amount));

        when(settlementRepository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement));

        return settlement;
    }
}