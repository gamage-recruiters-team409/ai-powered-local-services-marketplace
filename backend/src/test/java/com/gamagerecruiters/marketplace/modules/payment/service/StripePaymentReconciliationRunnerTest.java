package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.gamagerecruiters.marketplace.modules.payment.service.StripePaymentReconciliationService.ReconciliationResult;

/**
 * Verifies explicit operator-controlled payment reconciliation.
 */
class StripePaymentReconciliationRunnerTest {

    private StripePaymentReconciliationService service;

    @BeforeEach
    void setUp() {
        service = mock(StripePaymentReconciliationService.class);
    }

    @Test
    void executesExplicitReconciliation() {
        when(service.reconcilePayment("pay_123"))
                .thenReturn(ReconciliationResult.CAPTURED);

        runner("pay_123", "RECONCILE")
                .run(new DefaultApplicationArguments());

        verify(service).reconcilePayment("pay_123");
        verifyNoMoreInteractions(service);
    }

    @Test
    void executesExplicitCheckoutExpiration() {
        when(service.expireCheckout("pay_123"))
                .thenReturn(ReconciliationResult.CHECKOUT_EXPIRED);

        runner("pay_123", "EXPIRE_CHECKOUT")
                .run(new DefaultApplicationArguments());

        verify(service).expireCheckout("pay_123");
        verifyNoMoreInteractions(service);
    }

    @Test
    void normalizesExplicitConfiguration() {
        when(service.reconcilePayment("pay_123"))
                .thenReturn(ReconciliationResult.ALREADY_CAPTURED);

        runner(" pay_123 ", " reconcile ")
                .run(new DefaultApplicationArguments());

        verify(service).reconcilePayment("pay_123");
        verifyNoMoreInteractions(service);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   "})
    void rejectsMissingPaymentId(String paymentId) {
        assertThrows(IllegalArgumentException.class,
                () -> runner(paymentId, "RECONCILE"));

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "UNKNOWN", "REFUND"})
    void rejectsInvalidOperation(String operation) {
        assertThrows(IllegalArgumentException.class,
                () -> runner("pay_123", operation));

        verifyNoInteractions(service);
    }

    @Test
    void unresolvedResultDoesNotTriggerAnotherOperation() {
        when(service.expireCheckout("pay_123"))
                .thenReturn(
                        ReconciliationResult.CHECKOUT_PAYMENT_PENDING);

        runner("pay_123", "EXPIRE_CHECKOUT")
                .run(new DefaultApplicationArguments());

        verify(service).expireCheckout("pay_123");
        verifyNoMoreInteractions(service);
    }

    @Test
    void propagatesGatewayOrTransactionFailure() {
        var failure = new IllegalStateException(
                "Reconciliation unavailable");

        when(service.reconcilePayment("pay_123"))
                .thenThrow(failure);

        var actual = assertThrows(
                IllegalStateException.class,
                () -> runner("pay_123", "RECONCILE")
                        .run(new DefaultApplicationArguments()));

        assertSame(failure, actual);
        verify(service).reconcilePayment("pay_123");
        verifyNoMoreInteractions(service);
    }

    @Test
    void rejectsNullReconciliationResult() {
        assertThrows(NullPointerException.class,
                () -> runner("pay_123", "RECONCILE")
                        .run(new DefaultApplicationArguments()));

        verify(service).reconcilePayment("pay_123");
        verifyNoMoreInteractions(service);
    }

    @Test
    void requiresExplicitActivationConfiguration() {
        var condition = StripePaymentReconciliationRunner.class
                .getAnnotation(ConditionalOnProperty.class);

        assertNotNull(condition);
        assertEquals(
                "app.payment.stripe.payment-reconciliation",
                condition.prefix());

        assertArrayEquals(
                new String[]{"enabled"}, condition.name());

        assertEquals("true", condition.havingValue());
        assertFalse(condition.matchIfMissing());
    }

    private StripePaymentReconciliationRunner runner(
            String paymentId, String operation) {

        return new StripePaymentReconciliationRunner(
                service, paymentId, operation);
    }
}