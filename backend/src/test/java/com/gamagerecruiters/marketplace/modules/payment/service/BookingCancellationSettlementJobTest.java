package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationOrchestrator.ProcessingOutcome;

class BookingCancellationSettlementJobTest {

    private static final Set<BookingCancellationSettlementStatus> RECOVERABLE_STATUSES = Set.of(
            BookingCancellationSettlementStatus.PENDING,
            BookingCancellationSettlementStatus.PROCESSING,
            BookingCancellationSettlementStatus.REFUND_PENDING,
            BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION);

    private BookingCancellationSettlementRepository repository;
    private BookingCancellationOrchestrator orchestrator;
    private BookingCancellationSettlementJob job;

    @BeforeEach
    void setUp() {

        repository = mock(
                BookingCancellationSettlementRepository.class);

        orchestrator = mock(
                BookingCancellationOrchestrator.class);

        job = new BookingCancellationSettlementJob(
                repository, orchestrator, 25);
    }

    @Test
    void queriesOnlyRecoverableStatusesWithBoundedBatch() {

        configure(List.of());

        job.run();

        verify(repository)
                .findByStatusInOrderByUpdatedAtAscBookingIdAsc(
                        RECOVERABLE_STATUSES,
                        PageRequest.of(0, 25));

        verifyNoInteractions(orchestrator);
    }

    @Test
    void processesPendingSettlement() {

        configure(List.of(candidate(
                "booking-1",
                BookingCancellationSettlementStatus.PENDING)));

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        job.run();

        verify(orchestrator).processSettlement("booking-1");
    }

    @Test
    void processesInterruptedSettlement() {

        configure(List.of(candidate(
                "booking-1",
                BookingCancellationSettlementStatus.PROCESSING)));

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        job.run();

        verify(orchestrator).processSettlement("booking-1");
    }

    @Test
    void retriesPendingRefundSettlement() {

        configure(List.of(candidate(
                "booking-1",
                BookingCancellationSettlementStatus.REFUND_PENDING)));

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(ProcessingOutcome.REFUND_PENDING);

        job.run();

        verify(orchestrator).processSettlement("booking-1");
    }

    @Test
    void checksSettlementRequiringReconciliation() {

        configure(List.of(candidate(
                "booking-1",
                BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION)));

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(
                        ProcessingOutcome.REQUIRES_RECONCILIATION);

        job.run();

        verify(orchestrator).processSettlement("booking-1");
    }

    @Test
    void handlesUnavailableProcessingClaim() {

        configure(List.of(candidate(
                "booking-1",
                BookingCancellationSettlementStatus.PROCESSING)));

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(ProcessingOutcome.SKIPPED);

        assertDoesNotThrow(job::run);

        verify(orchestrator).processSettlement("booking-1");
    }

    @Test
    void continuesAfterFailedSettlementOutcome() {

        configureTwoCandidates();

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(ProcessingOutcome.FAILED);

        when(orchestrator.processSettlement("booking-2"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        job.run();

        verify(orchestrator).processSettlement("booking-1");
        verify(orchestrator).processSettlement("booking-2");
    }

    @Test
    void continuesAfterProcessingException() {

        configureTwoCandidates();

        when(orchestrator.processSettlement("booking-1"))
                .thenThrow(new IllegalStateException(
                        "Processing failed"));

        when(orchestrator.processSettlement("booking-2"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        assertDoesNotThrow(job::run);

        verify(orchestrator).processSettlement("booking-2");
    }

    @Test
    void continuesAfterNullProcessingOutcome() {

        configureTwoCandidates();

        when(orchestrator.processSettlement("booking-1"))
                .thenReturn(null);

        when(orchestrator.processSettlement("booking-2"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        assertDoesNotThrow(job::run);

        verify(orchestrator).processSettlement("booking-2");
    }

    @Test
    void skipsCompletedAndFailedCandidates() {

        configure(List.of(
                candidate(
                        "booking-1",
                        BookingCancellationSettlementStatus.COMPLETED),
                candidate(
                        "booking-2",
                        BookingCancellationSettlementStatus.FAILED)));

        job.run();

        verifyNoInteractions(orchestrator);
    }

    @Test
    void skipsInvalidBookingIdentities() {

        configure(List.of(
                candidate(null,
                        BookingCancellationSettlementStatus.PENDING),
                candidate("",
                        BookingCancellationSettlementStatus.PENDING),
                candidate(" ",
                        BookingCancellationSettlementStatus.PENDING),
                candidate(" booking-1 ",
                        BookingCancellationSettlementStatus.PENDING)));

        job.run();

        verifyNoInteractions(orchestrator);
    }

    @Test
    void skipsCandidateWithMissingStatus() {

        configure(List.of(candidate("booking-1", null)));

        job.run();

        verifyNoInteractions(orchestrator);
    }

    @Test
    void continuesAfterNullCandidate() {

        configure(Arrays.asList(
                null,
                candidate(
                        "booking-2",
                        BookingCancellationSettlementStatus.PENDING)));

        when(orchestrator.processSettlement("booking-2"))
                .thenReturn(ProcessingOutcome.COMPLETED);

        job.run();

        verify(orchestrator).processSettlement("booking-2");
    }

    @Test
    void rejectsNullCandidateList() {

        configure(null);

        assertThrows(NullPointerException.class, job::run);

        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsOversizedCandidateBatch() {

        var candidate = candidate(
                "booking-1",
                BookingCancellationSettlementStatus.PENDING);

        configure(java.util.Collections.nCopies(26, candidate));

        assertThrows(IllegalStateException.class, job::run);

        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsInvalidBatchSizes() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BookingCancellationSettlementJob(
                        repository, orchestrator, 0));

        assertThrows(
                IllegalArgumentException.class,
                () -> new BookingCancellationSettlementJob(
                        repository, orchestrator, -1));

        assertThrows(
                IllegalArgumentException.class,
                () -> new BookingCancellationSettlementJob(
                        repository, orchestrator, 101));
    }

    @Test
    void acceptsValidBatchSizeBoundaries() {

        assertDoesNotThrow(
                () -> new BookingCancellationSettlementJob(
                        repository, orchestrator, 1));

        assertDoesNotThrow(
                () -> new BookingCancellationSettlementJob(
                        repository, orchestrator, 100));
    }

    @Test
    void rejectsMissingDependencies() {

        assertThrows(
                NullPointerException.class,
                () -> new BookingCancellationSettlementJob(
                        null, orchestrator, 25));

        assertThrows(
                NullPointerException.class,
                () -> new BookingCancellationSettlementJob(
                        repository, null, 25));
    }

    @Test
    void queriesFreshCandidatesOnEveryExecution() {

        configure(List.of());

        job.run();
        job.run();

        verify(repository, times(2))
                .findByStatusInOrderByUpdatedAtAscBookingIdAsc(
                        RECOVERABLE_STATUSES,
                        PageRequest.of(0, 25));
    }

    private void configure(
            List<BookingCancellationSettlement> candidates) {

        when(repository
                .findByStatusInOrderByUpdatedAtAscBookingIdAsc(
                        anyCollection(), any(PageRequest.class)))
                .thenReturn(candidates);
    }

    private void configureTwoCandidates() {

        configure(List.of(
                candidate(
                        "booking-1",
                        BookingCancellationSettlementStatus.PENDING),
                candidate(
                        "booking-2",
                        BookingCancellationSettlementStatus.PENDING)));
    }

    private BookingCancellationSettlement candidate(
            String bookingId,
            BookingCancellationSettlementStatus status) {

        var settlement = mock(
                BookingCancellationSettlement.class);

        when(settlement.getBookingId()).thenReturn(bookingId);
        when(settlement.getStatus()).thenReturn(status);

        return settlement;
    }
}