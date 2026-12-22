package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;

class EarningsRecognitionJobTest {
    private final PaymentCaptureEvidenceResolver recurringCaptureEvidence = mock(PaymentCaptureEvidenceResolver.class);
    @Test
    void recognizesRecurringVisitWithVerifiedParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenReturn("pi_test");
        job.run();
        verify(recurringCaptureEvidence).resolvePaymentIntent(payment);
        verify(lifecycleService).recordPendingEarnings(PAYMENT_ID);
    }

    @Test
    void rejectsRecurringVisitWithInvalidParent() {
        when(payment.getRecurringSeriesPaymentId()).thenReturn("series-test");
        when(payment.getGatewayPaymentIntentId()).thenReturn(null);
        when(recurringCaptureEvidence.resolvePaymentIntent(payment)).thenThrow(new IllegalStateException("Invalid parent"));
        job.run();
        verify(recurringCaptureEvidence).resolvePaymentIntent(payment);
        verifyNoInteractions(lifecycleService);
    }


    private static final String PAYMENT_ID = "payment-1";
    private static final String BOOKING_ID = "booking-1";
    private static final String CUSTOMER_ID = "customer-1";

    private static final Instant PAID_AT = Instant.parse("2026-01-01T10:00:00Z");

    private static final Instant CONFIRMED_AT = Instant.parse("2026-01-02T10:00:00Z");

    private PaymentRepository repository;
    private PaymentPersistenceService persistenceService;
    private BookingFacade bookingFacade;
    private CompletionLookup completionLookup;
    private EarningsLifecycleService lifecycleService;

    private EarningsRecognitionJob job;
    private Payment payment;
    private BookingParticipants participants;

    @BeforeEach
    void setUp() {

        repository = mock(PaymentRepository.class);
        persistenceService = mock(PaymentPersistenceService.class);
        bookingFacade = mock(BookingFacade.class);
        completionLookup = mock(CompletionLookup.class);
        lifecycleService = mock(EarningsLifecycleService.class);

        job = createJob(25);

        payment = mock(Payment.class);
        participants = mock(BookingParticipants.class);

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of(candidate(PAYMENT_ID)));

        when(persistenceService.findPaymentById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        when(payment.getId()).thenReturn(PAYMENT_ID);
        when(payment.getBookingId()).thenReturn(BOOKING_ID);
        when(payment.getCustomerId()).thenReturn(CUSTOMER_ID);
        when(payment.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(payment.getPaidAt()).thenReturn(PAID_AT);
        when(payment.getGatewayPaymentIntentId())
                .thenReturn("pi_verified");

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants);

        when(participants.bookingId()).thenReturn(BOOKING_ID);
        when(participants.customerId()).thenReturn(CUSTOMER_ID);
        when(participants.status()).thenReturn(BookingStatus.COMPLETED);

        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(CONFIRMED_AT));

        when(lifecycleService.recordPendingEarnings(PAYMENT_ID))
                .thenReturn(mock(EarningsLedgerEntry.class));
    }

    @Test
    void recognizesVerifiedCompletedPayment() {

        job.run();

        verify(lifecycleService).recordPendingEarnings(PAYMENT_ID);
    }

    @Test
    void recognizesEligiblePartiallyRefundedPayment() {

        when(payment.getStatus())
                .thenReturn(PaymentStatus.PARTIALLY_REFUNDED);

        job.run();

        verify(lifecycleService).recordPendingEarnings(PAYMENT_ID);
    }

    @Test
    void skipsMissingPayment() {

        when(persistenceService.findPaymentById(PAYMENT_ID))
                .thenReturn(Optional.empty());

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsMismatchedPaymentIdentity() {

        when(payment.getId()).thenReturn("different-payment");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsInitiatedPayment() {

        when(payment.getStatus()).thenReturn(PaymentStatus.INITIATED);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsFullyRefundedPayment() {

        when(payment.getStatus()).thenReturn(PaymentStatus.REFUNDED);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsPaymentWithRefundReservation() {

        when(payment.getRefundReservationToken())
                .thenReturn("refund-token");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsPaymentWithCheckoutReservation() {

        when(payment.getCheckoutReservationToken())
                .thenReturn("checkout-token");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsMissingCaptureTimestamp() {

        when(payment.getPaidAt()).thenReturn(null);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsFutureCaptureTimestamp() {

        when(payment.getPaidAt())
                .thenReturn(Instant.now().plusSeconds(3600));

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsMissingGatewayPaymentIntent() {

        when(payment.getGatewayPaymentIntentId()).thenReturn(null);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsMissingBookingId() {

        when(payment.getBookingId()).thenReturn(" ");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsMissingBookingParticipants() {

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(null);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsBookingIdentityMismatch() {

        when(participants.bookingId()).thenReturn("different-booking");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsCustomerOwnershipMismatch() {

        when(participants.customerId()).thenReturn("different-customer");

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsUncompletedBooking() {

        when(participants.status()).thenReturn(BookingStatus.CONFIRMED);

        job.run();

        verifyNoInteractions(lifecycleService);
        verifyNoInteractions(completionLookup);
    }

    @Test
    void skipsCancelledBooking() {

        when(participants.status())
                .thenReturn(BookingStatus.CANCELLED_BY_CUSTOMER);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsDisputedBooking() {

        when(participants.status()).thenReturn(BookingStatus.DISPUTED);

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsMissingCompletionConfirmation() {

        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.empty());

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsFutureCompletionConfirmation() {

        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(
                        Instant.now().plusSeconds(3600)));

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsConfirmationBeforePaymentCapture() {

        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(PAID_AT.minusSeconds(1)));

        job.run();

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void handlesEmptyCandidateBatch() {

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of());

        job.run();

        verifyNoInteractions(persistenceService, lifecycleService);
    }

    @Test
    void rejectsNullCandidateBatch() {

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(null);

        assertThrows(NullPointerException.class, job::run);
    }

    @Test
    void rejectsOversizedCandidateBatch() {

        EarningsRecognitionJob smallJob = createJob(1);

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 1)))
                .thenReturn(List.of(
                        candidate("payment-1"),
                        candidate("payment-2")));

        assertThrows(IllegalStateException.class, smallJob::run);

        verifyNoInteractions(lifecycleService);
    }

    @Test
    void skipsAmbiguousStringObjectId() {

        String ambiguousId = new ObjectId().toHexString();

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of(candidate(ambiguousId)));

        job.run();

        verifyNoInteractions(persistenceService, lifecycleService);
    }

    @Test
    void skipsUnsupportedCandidateIdType() {

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of(candidate(123)));

        job.run();

        verifyNoInteractions(persistenceService, lifecycleService);
    }

    @Test
    void resolvesBsonObjectId() {

        ObjectId objectId = new ObjectId();
        String id = objectId.toHexString();

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of(candidate(objectId)));

        when(persistenceService.findPaymentById(id))
                .thenReturn(Optional.empty());

        job.run();

        verify(persistenceService).findPaymentById(id);
    }

    @Test
    void advancesCursorAfterFullBatch() {

        EarningsRecognitionJob smallJob = createJob(1);
        PageRequest page = PageRequest.of(0, 1);

        when(repository.findEarningsRecognitionCandidates(page))
                .thenReturn(List.of(candidate(PAYMENT_ID)));

        when(repository.findEarningsRecognitionCandidatesAfter(
                PAYMENT_ID, page))
                .thenReturn(List.of());

        smallJob.run();
        smallJob.run();

        verify(repository).findEarningsRecognitionCandidatesAfter(
                PAYMENT_ID, page);
    }

    @Test
    void resetsCursorAfterEmptyContinuationBatch() {

        EarningsRecognitionJob smallJob = createJob(1);
        PageRequest page = PageRequest.of(0, 1);

        when(repository.findEarningsRecognitionCandidates(page))
                .thenReturn(List.of(candidate(PAYMENT_ID)));

        when(repository.findEarningsRecognitionCandidatesAfter(
                PAYMENT_ID, page))
                .thenReturn(List.of());

        smallJob.run();
        smallJob.run();
        smallJob.run();

        verify(repository, times(2))
                .findEarningsRecognitionCandidates(page);
    }

    @Test
    void resetsCursorAfterShortBatch() {

        job.run();
        job.run();

        verify(repository, times(2))
                .findEarningsRecognitionCandidates(
                        PageRequest.of(0, 25));

        verify(repository, never())
                .findEarningsRecognitionCandidatesAfter(
                        any(), any());
    }

    @Test
    void continuesAfterIndividualCandidateFailure() {

        when(repository.findEarningsRecognitionCandidates(
                PageRequest.of(0, 25)))
                .thenReturn(List.of(
                        candidate("failed-payment"),
                        candidate(PAYMENT_ID)));

        when(persistenceService.findPaymentById("failed-payment"))
                .thenThrow(new IllegalStateException("Database failure"));

        assertDoesNotThrow(job::run);

        verify(lifecycleService).recordPendingEarnings(PAYMENT_ID);
    }

    @Test
    void advancesCursorAfterRecognitionFailure() {

        EarningsRecognitionJob smallJob = createJob(1);
        PageRequest page = PageRequest.of(0, 1);

        when(repository.findEarningsRecognitionCandidates(page))
                .thenReturn(List.of(candidate(PAYMENT_ID)));

        when(repository.findEarningsRecognitionCandidatesAfter(
                PAYMENT_ID, page))
                .thenReturn(List.of());

        when(lifecycleService.recordPendingEarnings(PAYMENT_ID))
                .thenThrow(new IllegalStateException(
                        "Recognition transaction failed"));

        assertDoesNotThrow(smallJob::run);
        assertDoesNotThrow(smallJob::run);

        verify(repository).findEarningsRecognitionCandidatesAfter(
                PAYMENT_ID, page);
    }

    @Test
    void rejectsInvalidBatchSizes() {

        assertThrows(IllegalArgumentException.class,
                () -> createJob(0));

        assertThrows(IllegalArgumentException.class,
                () -> createJob(101));
    }

    @Test
    void acceptsBoundaryBatchSizes() {

        assertDoesNotThrow(() -> createJob(1));
        assertDoesNotThrow(() -> createJob(100));
    }

    private EarningsRecognitionJob createJob(int batchSize) {

        return new EarningsRecognitionJob(
                recurringCaptureEvidence,
                repository,
                persistenceService,
                bookingFacade,
                completionLookup,
                lifecycleService,
                batchSize);
    }

    private static Document candidate(Object id) {

        return new Document("_id", id);
    }
}