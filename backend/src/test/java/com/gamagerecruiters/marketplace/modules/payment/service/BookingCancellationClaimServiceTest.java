package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

class BookingCancellationClaimServiceTest {

    private BookingCancellationSettlementRepository repository;
    private BookingCancellationSettlement settlement;
    private BookingCancellationClaimService service;

    @BeforeEach
    void setUp() {
        repository = mock(
                BookingCancellationSettlementRepository.class);

        settlement = mock(BookingCancellationSettlement.class);

        service = new BookingCancellationClaimService(repository);

        when(repository.findById("booking-1"))
                .thenReturn(Optional.of(settlement));

        when(settlement.getBookingId()).thenReturn("booking-1");
        when(settlement.getVersion()).thenReturn(0L);
        when(settlement.getUpdatedAt()).thenReturn(Instant.now());

        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.PENDING);

        when(repository.save(settlement)).thenReturn(settlement);
    }

    @Test
    void claimsPendingSettlement() {
        assertSame(settlement,
                service.claim("booking-1").orElseThrow());

        verify(settlement).markProcessing(any(Instant.class));
        verify(repository).save(settlement);
    }

    @Test
    void resumesRefundPendingSettlement() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.REFUND_PENDING);

        assertTrue(service.claim("booking-1").isPresent());
    }

    @Test
    void resumesReconciliationSettlement() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION);

        assertTrue(service.claim("booking-1").isPresent());
    }

    @Test
    void skipsActiveProcessingClaim() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.PROCESSING);

        assertTrue(service.claim("booking-1").isEmpty());

        verify(repository, never()).save(any());
    }

    @Test
    void recoversExpiredProcessingClaim() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.PROCESSING);

        when(settlement.getUpdatedAt())
                .thenReturn(Instant.now().minusSeconds(601));

        assertTrue(service.claim("booking-1").isPresent());
        verify(repository).save(settlement);
    }

    @Test
    void skipsCompletedSettlement() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.COMPLETED);

        assertTrue(service.claim("booking-1").isEmpty());
        verify(repository, never()).save(any());
    }

    @Test
    void skipsFailedSettlement() {
        when(settlement.getStatus()).thenReturn(
                BookingCancellationSettlementStatus.FAILED);

        assertTrue(service.claim("booking-1").isEmpty());
        verify(repository, never()).save(any());
    }

    @Test
    void skipsClaimWhenAnotherWorkerWins() {
        when(repository.save(settlement)).thenThrow(
                new OptimisticLockingFailureException("Concurrent claim"));

        assertTrue(service.claim("booking-1").isEmpty());
    }

    @Test
    void rejectsMissingSettlement() {
        when(repository.findById("booking-1"))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> service.claim("booking-1"));
    }

    @Test
    void rejectsMissingVersion() {
        when(settlement.getVersion()).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.claim("booking-1"));
    }

    @Test
    void rejectsMismatchedBookingIdentity() {
        when(settlement.getBookingId()).thenReturn("another-booking");

        assertThrows(IllegalStateException.class,
                () -> service.claim("booking-1"));
    }

    @Test
    void rejectsFutureUpdateTime() {
        when(settlement.getUpdatedAt())
                .thenReturn(Instant.now().plusSeconds(600));

        assertThrows(IllegalStateException.class,
                () -> service.claim("booking-1"));
    }

    @Test
    void rejectsBlankBookingId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.claim(" "));

        verifyNoInteractions(repository);
    }

    @Test
    void rejectsActiveTransaction() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        try {
            assertThrows(IllegalStateException.class,
                    () -> service.claim("booking-1"));

            verifyNoInteractions(repository);
        } finally {
            TransactionSynchronizationManager
                    .setActualTransactionActive(false);
        }
    }
}