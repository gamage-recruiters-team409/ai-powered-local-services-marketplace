package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static com.gamagerecruiters.marketplace.modules.payment.service.EarningsReleaseTransactionService.ReleaseResult.*;

import java.util.Arrays;
import java.util.List;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;

class EarningsReleaseJobTest {

    private PaymentRepository paymentRepository;
    private EarningsReleaseTransactionService releaseService;
    private EarningsReleaseJob job;

    private static final int BATCH_SIZE = 2;

    private static final PageRequest PAGE = PageRequest.of(0, BATCH_SIZE);

    @BeforeEach
    void setUp() {

        paymentRepository = mock(PaymentRepository.class);

        releaseService = mock(EarningsReleaseTransactionService.class);

        job = new EarningsReleaseJob(
                paymentRepository,
                releaseService,
                BATCH_SIZE);

        when(releaseService.releaseMaturedEarnings(anyString()))
                .thenReturn(RELEASED);
    }

    @Test
    void releasesEligiblePayment() {

        candidates(candidate("payment-1"));

        job.run();

        verify(releaseService)
                .releaseMaturedEarnings("payment-1");
    }

    @Test
    void processesAllCandidatesInBatch() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        job.run();

        verify(releaseService)
                .releaseMaturedEarnings("payment-1");

        verify(releaseService)
                .releaseMaturedEarnings("payment-2");
    }

    @Test
    void doesNotProcessEmptyBatch() {

        candidates();

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void continuesAfterIndividualPaymentFailure() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenThrow(new IllegalStateException(
                        "Payment processing failed"));

        assertDoesNotThrow(job::run);

        verify(releaseService)
                .releaseMaturedEarnings("payment-2");
    }

    @Test
    void skipsAlreadyReleasedPayment() {

        candidates(candidate("payment-1"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(ALREADY_RELEASED);

        assertDoesNotThrow(job::run);

        verify(releaseService, times(1))
                .releaseMaturedEarnings("payment-1");
    }

    @Test
    void skipsIneligiblePayment() {

        candidates(candidate("payment-1"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(NOT_ELIGIBLE);

        assertDoesNotThrow(job::run);
    }

    @Test
    void skipsImmaturePayment() {

        candidates(candidate("payment-1"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(NOT_MATURED);

        assertDoesNotThrow(job::run);
    }

    @Test
    void skipsPaymentWithoutPendingEarnings() {

        candidates(candidate("payment-1"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(NO_PENDING_EARNINGS);

        assertDoesNotThrow(job::run);
    }

    @Test
    void continuesWhenRecognitionHistoryIsMissing() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(NOT_RECOGNIZED);

        assertDoesNotThrow(job::run);

        verify(releaseService)
                .releaseMaturedEarnings("payment-2");
    }

    @Test
    void continuesWhenReleaseResultIsNull() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(null);

        assertDoesNotThrow(job::run);

        verify(releaseService)
                .releaseMaturedEarnings("payment-2");
    }

    @Test
    void convertsObjectIdToHexString() {

        ObjectId id = new ObjectId();

        candidates(candidate(id));

        job.run();

        verify(releaseService)
                .releaseMaturedEarnings(id.toHexString());
    }

    @Test
    void rejectsAmbiguousHexStringId() {

        candidates(candidate(new ObjectId().toHexString()));

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsBlankPaymentId() {

        candidates(candidate(" "));

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsNonNormalizedPaymentId() {

        candidates(candidate(" payment-1 "));

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsUnsupportedBsonIdType() {

        candidates(candidate(123));

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsMissingPaymentId() {

        candidates(new Document());

        job.run();

        verifyNoInteractions(releaseService);
    }

    @Test
    void skipsNullCandidateAndContinues() {

        when(paymentRepository.findEarningsReleaseCandidates(PAGE))
                .thenReturn(Arrays.asList(
                        null,
                        candidate("payment-2")));

        job.run();

        verify(releaseService)
                .releaseMaturedEarnings("payment-2");

        verifyNoMoreInteractions(releaseService);
    }

    @Test
    void advancesCursorAfterFullBatch() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(paymentRepository.findEarningsReleaseCandidatesAfter(
                "payment-2", PAGE))
                .thenReturn(List.of(candidate("payment-3")));

        job.run();
        job.run();

        verify(paymentRepository)
                .findEarningsReleaseCandidatesAfter(
                        "payment-2", PAGE);

        verify(releaseService)
                .releaseMaturedEarnings("payment-3");
    }

    @Test
    void preservesOriginalBsonCursorType() {

        ObjectId first = new ObjectId();
        ObjectId second = new ObjectId();

        candidates(candidate(first), candidate(second));

        when(paymentRepository.findEarningsReleaseCandidatesAfter(
                second, PAGE))
                .thenReturn(List.of());

        job.run();
        job.run();

        verify(paymentRepository)
                .findEarningsReleaseCandidatesAfter(second, PAGE);
    }

    @Test
    void advancesCursorDespiteProcessingFailure() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(releaseService.releaseMaturedEarnings("payment-2"))
                .thenThrow(new IllegalStateException("Failure"));

        when(paymentRepository.findEarningsReleaseCandidatesAfter(
                "payment-2", PAGE))
                .thenReturn(List.of());

        job.run();
        job.run();

        verify(paymentRepository)
                .findEarningsReleaseCandidatesAfter(
                        "payment-2", PAGE);
    }

    @Test
    void resetsCursorAfterShortBatch() {

        candidates(candidate("payment-1"));

        job.run();
        job.run();

        verify(paymentRepository, times(2))
                .findEarningsReleaseCandidates(PAGE);

        verify(paymentRepository, never())
                .findEarningsReleaseCandidatesAfter(any(), any());
    }

    @Test
    void resetsCursorAfterEmptyContinuation() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"));

        when(paymentRepository.findEarningsReleaseCandidatesAfter(
                "payment-2", PAGE))
                .thenReturn(List.of());

        job.run();
        job.run();
        job.run();

        verify(paymentRepository, times(2))
                .findEarningsReleaseCandidates(PAGE);
    }

    @Test
    void revisitsPreviouslyImmaturePayment() {

        candidates(candidate("payment-1"));

        when(releaseService.releaseMaturedEarnings("payment-1"))
                .thenReturn(NOT_MATURED, RELEASED);

        job.run();
        job.run();

        verify(releaseService, times(2))
                .releaseMaturedEarnings("payment-1");
    }

    @Test
    void rejectsOversizedRepositoryBatch() {

        candidates(
                candidate("payment-1"),
                candidate("payment-2"),
                candidate("payment-3"));

        assertThrows(IllegalStateException.class, job::run);

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsNullRepositoryResult() {

        when(paymentRepository.findEarningsReleaseCandidates(PAGE))
                .thenReturn(null);

        assertThrows(NullPointerException.class, job::run);

        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsZeroBatchSize() {

        assertThrows(IllegalArgumentException.class,
                () -> new EarningsReleaseJob(
                        paymentRepository, releaseService, 0));
    }

    @Test
    void rejectsNegativeBatchSize() {

        assertThrows(IllegalArgumentException.class,
                () -> new EarningsReleaseJob(
                        paymentRepository, releaseService, -1));
    }

    @Test
    void rejectsBatchSizeAboveMaximum() {

        assertThrows(IllegalArgumentException.class,
                () -> new EarningsReleaseJob(
                        paymentRepository, releaseService, 101));
    }

    @Test
    void acceptsMinimumBatchSize() {

        assertDoesNotThrow(
                () -> new EarningsReleaseJob(
                        paymentRepository, releaseService, 1));
    }

    @Test
    void acceptsMaximumBatchSize() {

        assertDoesNotThrow(
                () -> new EarningsReleaseJob(
                        paymentRepository, releaseService, 100));
    }

    private void candidates(Document... documents) {

        when(paymentRepository.findEarningsReleaseCandidates(PAGE))
                .thenReturn(List.of(documents));
    }

    private static Document candidate(Object id) {

        return new Document("_id", id);
    }
}