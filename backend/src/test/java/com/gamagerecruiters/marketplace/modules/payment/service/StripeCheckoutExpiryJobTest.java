package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;

import org.bson.Document;
import org.bson.types.ObjectId;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.StripePaymentReconciliationService.ReconciliationResult;

/**
 * Verifies bounded and default-disabled Checkout expiry coordination.
 */
class StripeCheckoutExpiryJobTest {

    private PaymentRepository repository;
    private StripePaymentReconciliationService service;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentRepository.class);
        service = mock(StripePaymentReconciliationService.class);
    }

    @Test
    void processesBoundedCandidateBatch() {
        var page = PageRequest.of(0, 2);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(
                        payment("pay_1"),
                        payment("pay_2")));

        when(service.expireCheckout("pay_1"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        when(service.expireCheckout("pay_2"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        job(2).run();

        var order = inOrder(repository, service);
        order.verify(repository).findCheckoutExpiryCandidates(page);
        order.verify(service).expireCheckout("pay_1");
        order.verify(service).expireCheckout("pay_2");

        verifyNoMoreInteractions(repository, service);
    }

    @Test
    void advancesCursorAcrossFullBatches() {
        var page = PageRequest.of(0, 1);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(payment("pay_1")));

        when(repository.findCheckoutExpiryCandidatesAfter("pay_1", page))
                .thenReturn(List.of(payment("pay_2")));

        when(service.expireCheckout(anyString()))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        var job = job(1);

        job.run();
        job.run();

        verify(repository).findCheckoutExpiryCandidates(page);
        verify(repository)
                .findCheckoutExpiryCandidatesAfter("pay_1", page);

        verify(service).expireCheckout("pay_1");
        verify(service).expireCheckout("pay_2");
    }

    @Test
    void resetsCursorAfterEmptyContinuation() {
        var page = PageRequest.of(0, 1);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(payment("pay_1")));

        when(repository.findCheckoutExpiryCandidatesAfter("pay_1", page))
                .thenReturn(List.of());

        when(service.expireCheckout("pay_1"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        var job = job(1);

        job.run();
        job.run();
        job.run();

        verify(repository, times(2))
                .findCheckoutExpiryCandidates(page);

        verify(repository)
                .findCheckoutExpiryCandidatesAfter("pay_1", page);
    }

    @Test
    void resetsCursorAfterPartialBatch() {
        var page = PageRequest.of(0, 2);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(payment("pay_1")));

        when(service.expireCheckout("pay_1"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        var job = job(2);

        job.run();
        job.run();

        verify(repository, times(2))
                .findCheckoutExpiryCandidates(page);

        verify(repository, never())
                .findCheckoutExpiryCandidatesAfter(any(), any());
    }

    @Test
    void candidateFailureDoesNotBlockRemainingPayments() {
        var page = PageRequest.of(0, 2);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(
                        payment("pay_1"),
                        payment("pay_2")));

        when(service.expireCheckout("pay_1"))
                .thenThrow(new IllegalStateException(
                        "Booking is not eligible for checkout expiration"));

        when(service.expireCheckout("pay_2"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        var job = job(2);

        assertDoesNotThrow(job::run);

        verify(service).expireCheckout("pay_1");
        verify(service).expireCheckout("pay_2");

        when(repository.findCheckoutExpiryCandidatesAfter("pay_2", page))
                .thenReturn(List.of());

        job.run();

        verify(repository)
                .findCheckoutExpiryCandidatesAfter("pay_2", page);
    }

    @Test
    void pendingPaymentDoesNotTriggerDuplicateOperation() {
        var page = PageRequest.of(0, 1);

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(payment("pay_1")));

        when(service.expireCheckout("pay_1"))
                .thenReturn(
                        ReconciliationResult.CHECKOUT_PAYMENT_PENDING);

        job(1).run();

        verify(service).expireCheckout("pay_1");
        verifyNoMoreInteractions(service);
    }

    @Test
    void emptyBatchDoesNotInvokeReconciliation() {
        when(repository.findCheckoutExpiryCandidates(PageRequest.of(0, 25)))
                .thenReturn(List.of());

        job(25).run();

        verifyNoInteractions(service);
    }

    @Test
    void rejectsOversizedRepositoryBatch() {
        when(repository.findCheckoutExpiryCandidates(PageRequest.of(0, 1)))
                .thenReturn(List.of(
                        payment("pay_1"),
                        payment("pay_2")));

        assertThrows(IllegalStateException.class, job(1)::run);

        verifyNoInteractions(service);
    }

    @Test
    void skipsInvalidPaymentIdentifier() {
        when(repository.findCheckoutExpiryCandidates(PageRequest.of(0, 2)))
                .thenReturn(List.of(
                        payment(" "),
                        payment("pay_2")));

        when(service.expireCheckout("pay_2"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        job(2).run();

        verify(service).expireCheckout("pay_2");
        verifyNoMoreInteractions(service);
    }

    @Test
    void nullResultDoesNotBlockRemainingCandidates() {
        when(repository.findCheckoutExpiryCandidates(PageRequest.of(0, 2)))
                .thenReturn(List.of(
                        payment("pay_1"),
                        payment("pay_2")));

        when(service.expireCheckout("pay_2"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        assertDoesNotThrow(job(2)::run);

        verify(service).expireCheckout("pay_1");
        verify(service).expireCheckout("pay_2");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void rejectsInvalidBatchSize(int batchSize) {
        assertThrows(IllegalArgumentException.class,
                () -> job(batchSize));

        verifyNoInteractions(repository, service);
    }

    @Test
    void rejectsDisabledBookingConfirmation() {
        assertThrows(IllegalStateException.class,
                () -> new StripeCheckoutExpiryJob(
                        repository, service, 25, false));

        verifyNoInteractions(repository, service);
    }

    @Test
    void requiresExplicitActivationAndExcludesTestProfile() {
        var condition = StripeCheckoutExpiryJob.class
                .getAnnotation(ConditionalOnProperty.class);

        assertNotNull(condition);

        assertEquals(
                "app.payment.stripe.checkout-expiry",
                condition.prefix());

        assertArrayEquals(
                new String[]{"enabled"}, condition.name());

        assertEquals("true", condition.havingValue());
        assertFalse(condition.matchIfMissing());

        var profile = StripeCheckoutExpiryJob.class
                .getAnnotation(Profile.class);

        assertNotNull(profile);
        assertArrayEquals(new String[]{"!test"}, profile.value());
    }

    private StripeCheckoutExpiryJob job(int batchSize) {
        return new StripeCheckoutExpiryJob(
                repository, service, batchSize, true);
    }

    @Test
    void preservesObjectIdCursorAcrossBatches() {
        var page = PageRequest.of(0, 1);
        var rawId = new ObjectId("000000000000000000000001");

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(new Document("_id", rawId)));

        when(repository.findCheckoutExpiryCandidatesAfter(rawId, page))
                .thenReturn(List.of());

        when(service.expireCheckout(rawId.toHexString()))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        var expiryJob = job(1);

        expiryJob.run();
        expiryJob.run();

        verify(service).expireCheckout(rawId.toHexString());
        verify(repository).findCheckoutExpiryCandidatesAfter(rawId, page);
    }

    @Test
    void skipsAmbiguousStringIdentifierWithoutLosingCursor() {
        var page = PageRequest.of(0, 1);
        String ambiguousId = "000000000000000000000001";

        when(repository.findCheckoutExpiryCandidates(page))
                .thenReturn(List.of(payment(ambiguousId)));

        when(repository.findCheckoutExpiryCandidatesAfter(ambiguousId, page))
                .thenReturn(List.of());

        var expiryJob = job(1);

        expiryJob.run();
        expiryJob.run();

        verifyNoInteractions(service);
        verify(repository).findCheckoutExpiryCandidatesAfter(
                ambiguousId, page);
    }

    private Document payment(String paymentId) {
        return new Document("_id", paymentId);
    }
}