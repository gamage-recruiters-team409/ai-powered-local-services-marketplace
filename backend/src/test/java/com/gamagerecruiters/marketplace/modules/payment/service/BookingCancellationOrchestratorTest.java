package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.OptimisticLockingFailureException;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationOrchestrator.ProcessingOutcome;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingResult;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationRefundProcessor.RefundProcessingStatus;

class BookingCancellationOrchestratorTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String REFUND_ID = "refund-001";

    private static final BigDecimal AMOUNT = money("10000");
    private static final BigDecimal COMMISSION = money("1000");
    private static final BigDecimal ZERO = money("0");

    private static final Instant TIME = Instant.parse("2026-11-30T10:00:00Z");

    private BookingCancellationSettlementRepository repository;
    private BookingCancellationClaimService claimService;
    private BookingCancellationRefundProcessor refundProcessor;
    private ProviderPenaltyAssessmentService penaltyService;
    private BookingCancellationEarningsService earningsService;

    private BookingCancellationOrchestrator orchestrator;

    @BeforeEach
    void setUp() {

        repository = mock(BookingCancellationSettlementRepository.class);

        claimService = mock(BookingCancellationClaimService.class);

        refundProcessor = mock(BookingCancellationRefundProcessor.class);

        penaltyService = mock(ProviderPenaltyAssessmentService.class);

        earningsService = mock(BookingCancellationEarningsService.class);

        orchestrator = new BookingCancellationOrchestrator(
                repository,
                claimService,
                refundProcessor,
                penaltyService,
                earningsService);

        when(repository.save(
                any(BookingCancellationSettlement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(earningsService.recognizeRetainedEarnings(BOOKING_ID))
                .thenReturn(Optional.of(
                        mock(EarningsLedgerEntry.class)));

        when(penaltyService.assessPenalty(BOOKING_ID))
                .thenReturn(Optional.of(
                        mock(EarningsLedgerEntry.class)));
    }

    @Test
    void skipsUnavailableClaim() {

        when(claimService.claim(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertEquals(
                ProcessingOutcome.SKIPPED,
                orchestrator.processSettlement(BOOKING_ID));

        verifyNoInteractions(
                refundProcessor,
                earningsService,
                penaltyService,
                repository);
    }

    @Test
    void completesCustomerFullRefund() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                100,
                0,
                RefundProcessingStatus.SUCCEEDED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, REFUND_ID);

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void recognizesRetainedEarningsAfterPartialRefund() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, REFUND_ID);

        InOrder order = inOrder(
                refundProcessor,
                earningsService,
                repository);

        order.verify(refundProcessor)
                .processRefund(settlement);

        order.verify(earningsService)
                .recognizeRetainedEarnings(BOOKING_ID);

        order.verify(repository).save(settlement);

        verifyNoInteractions(penaltyService);
    }

    @Test
    void recognizesRetainedEarningsForZeroRefund() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                0,
                0,
                RefundProcessingStatus.NOT_REQUIRED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, null);

        verify(earningsService)
                .recognizeRetainedEarnings(BOOKING_ID);

        verifyNoInteractions(penaltyService);
    }

    @Test
    void permitsZeroProviderEntitlement() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                0,
                0,
                RefundProcessingStatus.NOT_REQUIRED,
                AMOUNT);

        when(earningsService.recognizeRetainedEarnings(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, null);
    }

    @Test
    void assessesProviderPenaltyAfterSuccessfulRefund() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.SUCCEEDED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, REFUND_ID);

        InOrder order = inOrder(
                refundProcessor,
                penaltyService,
                repository);

        order.verify(refundProcessor)
                .processRefund(settlement);

        order.verify(penaltyService)
                .assessPenalty(BOOKING_ID);

        order.verify(repository).save(settlement);

        verifyNoInteractions(earningsService);
    }

    @Test
    void completesProviderRefundWithoutPenaltyWhenRateIsZero() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                0,
                RefundProcessingStatus.SUCCEEDED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(settlement, REFUND_ID);

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void persistsPendingRefundWithoutRecognizingEarnings() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.PENDING);

        assertEquals(
                ProcessingOutcome.REFUND_PENDING,
                orchestrator.processSettlement(BOOKING_ID));

        assertEquals(
                BookingCancellationSettlementStatus.REFUND_PENDING,
                settlement.getStatus());

        assertEquals(REFUND_ID, settlement.getRefundOperationId());
        assertNull(settlement.getCompletedAt());

        verify(repository).save(settlement);
        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void doesNotAssessPenaltyWhileRefundIsPending() {

        configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.PENDING);

        assertEquals(
                ProcessingOutcome.REFUND_PENDING,
                orchestrator.processSettlement(BOOKING_ID));

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void persistsRefundReconciliationState() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.REQUIRES_RECONCILIATION);

        assertEquals(
                ProcessingOutcome.REQUIRES_RECONCILIATION,
                orchestrator.processSettlement(BOOKING_ID));

        assertEquals(
                BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION,
                settlement.getStatus());

        assertEquals(REFUND_ID, settlement.getRefundOperationId());
        assertNull(settlement.getCompletedAt());

        verify(repository).save(settlement);
        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void persistsFailedRefundWithoutFinancialFinalization() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.FAILED);

        assertEquals(
                ProcessingOutcome.FAILED,
                orchestrator.processSettlement(BOOKING_ID));

        assertEquals(
                BookingCancellationSettlementStatus.FAILED,
                settlement.getStatus());

        assertNull(settlement.getCompletedAt());

        verify(repository).save(settlement);
        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void rejectsMissingRequiredRefund() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.NOT_REQUIRED);

        assertProcessingFailure(settlement);

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void rejectsUnexpectedSuccessfulRefundForZeroRefundPolicy() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                0,
                0,
                RefundProcessingStatus.SUCCEEDED);

        assertProcessingFailure(settlement);

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void doesNotCompleteWhenEarningsRecognitionFails() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        when(earningsService.recognizeRetainedEarnings(BOOKING_ID))
                .thenThrow(new IllegalStateException(
                        "Recognition failed"));

        assertProcessingFailure(settlement);

        verifyNoInteractions(penaltyService);
    }

    @Test
    void doesNotCompleteWhenPenaltyAssessmentFails() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.SUCCEEDED);

        when(penaltyService.assessPenalty(BOOKING_ID))
                .thenThrow(new IllegalStateException(
                        "Penalty assessment failed"));

        assertProcessingFailure(settlement);
    }

    @Test
    void rejectsMissingRequiredPenaltyAssessment() {

        var settlement = configure(
                BookingParty.PROVIDER,
                100,
                30,
                RefundProcessingStatus.SUCCEEDED);

        when(penaltyService.assessPenalty(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertProcessingFailure(settlement);
    }

    @Test
    void preservesProcessingStateWhenRefundProcessorFails() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        when(refundProcessor.processRefund(settlement))
                .thenThrow(new IllegalStateException(
                        "Refund processing failed"));

        assertProcessingFailure(settlement);

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void rejectsNullRefundProcessingResult() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        when(refundProcessor.processRefund(settlement))
                .thenReturn(null);

        assertThrows(
                NullPointerException.class,
                () -> orchestrator.processSettlement(BOOKING_ID));

        assertEquals(
                BookingCancellationSettlementStatus.PROCESSING,
                settlement.getStatus());

        verifyNoInteractions(
                repository,
                earningsService,
                penaltyService);
    }

    @Test
    void skipsCompletionWhenAnotherWorkerOwnsNewerVersion() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        doThrow(new OptimisticLockingFailureException(
                "Settlement version changed"))
                .when(repository).save(settlement);

        assertEquals(
                ProcessingOutcome.SKIPPED,
                orchestrator.processSettlement(BOOKING_ID));

        verify(earningsService)
                .recognizeRetainedEarnings(BOOKING_ID);
    }

    @Test
    void skipsPendingOutcomeWhenAnotherWorkerOwnsNewerVersion() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.PENDING);

        doThrow(new OptimisticLockingFailureException(
                "Settlement version changed"))
                .when(repository).save(settlement);

        assertEquals(
                ProcessingOutcome.SKIPPED,
                orchestrator.processSettlement(BOOKING_ID));

        verifyNoInteractions(earningsService, penaltyService);
    }

    @Test
    void propagatesUnexpectedPersistenceFailure() {

        var settlement = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        doThrow(new IllegalStateException("Database unavailable"))
                .when(repository).save(settlement);

        assertThrows(
                IllegalStateException.class,
                () -> orchestrator.processSettlement(BOOKING_ID));

        verify(earningsService)
                .recognizeRetainedEarnings(BOOKING_ID);
    }

    @Test
    void retriesRecognitionUsingSameBookingIdentity() {

        var first = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        doThrow(new OptimisticLockingFailureException(
                "Settlement version changed"))
                .when(repository).save(first);

        assertEquals(
                ProcessingOutcome.SKIPPED,
                orchestrator.processSettlement(BOOKING_ID));

        var retry = configure(
                BookingParty.CUSTOMER,
                50,
                0,
                RefundProcessingStatus.SUCCEEDED);

        assertEquals(
                ProcessingOutcome.COMPLETED,
                orchestrator.processSettlement(BOOKING_ID));

        assertCompleted(retry, REFUND_ID);

        verify(earningsService, times(2))
                .recognizeRetainedEarnings(BOOKING_ID);
    }

    private void assertProcessingFailure(
            BookingCancellationSettlement settlement) {

        assertThrows(
                IllegalStateException.class,
                () -> orchestrator.processSettlement(BOOKING_ID));

        assertEquals(
                BookingCancellationSettlementStatus.PROCESSING,
                settlement.getStatus());

        assertNull(settlement.getCompletedAt());

        verifyNoInteractions(repository);
    }

    private void assertCompleted(
            BookingCancellationSettlement settlement,
            String refundId) {

        assertEquals(
                BookingCancellationSettlementStatus.COMPLETED,
                settlement.getStatus());

        assertEquals(
                refundId,
                settlement.getRefundOperationId());

        assertNotNull(settlement.getCompletedAt());

        verify(repository).save(settlement);
    }

    private BookingCancellationSettlement configure(
            BookingParty party,
            int refundPercent,
            int penaltyPercent,
            RefundProcessingStatus refundStatus) {

        return configure(
                party,
                refundPercent,
                penaltyPercent,
                refundStatus,
                COMMISSION);
    }

    private BookingCancellationSettlement configure(
            BookingParty party,
            int refundPercent,
            int penaltyPercent,
            RefundProcessingStatus refundStatus,
            BigDecimal commission) {

        BookingCancellationSettlement settlement = new BookingCancellationSettlement(
                BOOKING_ID,
                "cancel-" + BOOKING_ID,
                "payment-001",
                "customer-001",
                "provider-001",
                "LKR",
                party,
                TIME,
                AMOUNT,
                commission,
                refundPercent,
                percentage(refundPercent),
                penaltyPercent,
                percentage(penaltyPercent),
                TIME);

        settlement.markProcessing(TIME.plusSeconds(1));

        when(claimService.claim(BOOKING_ID))
                .thenReturn(Optional.of(settlement));

        when(refundProcessor.processRefund(settlement))
                .thenReturn(new RefundProcessingResult(
                        refundStatus,
                        refundStatus == RefundProcessingStatus.NOT_REQUIRED
                                ? null
                                : REFUND_ID));

        return settlement;
    }

    private static BigDecimal percentage(int percent) {

        return AMOUNT
                .multiply(BigDecimal.valueOf(percent))
                .divide(BigDecimal.valueOf(100))
                .setScale(2);
    }

    private static BigDecimal money(String value) {

        return new BigDecimal(value).setScale(2);
    }
}