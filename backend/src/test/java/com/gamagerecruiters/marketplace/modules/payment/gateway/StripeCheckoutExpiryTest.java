package com.gamagerecruiters.marketplace.modules.payment.gateway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.gamagerecruiters.marketplace.modules.payment.config.StripeGatewayProperties;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.checkout.Session;

/**
 * Verifies Checkout expiration and financial safety without network calls.
 */
class StripeCheckoutExpiryTest {

    private static final String SESSION_ID = "cs_test_123";
    private static final String PAYMENT_ID = "payment-123";
    private static final String INTENT_ID = "pi_test123";
    private static final String SECRET = "sk_test_example";
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    private StripeGatewayProperties properties;
    private StripeCheckoutGateway.StripeSessionRetriever retriever;
    private StripeCheckoutGateway.StripeSessionExpirer expirer;
    private StripeCheckoutGateway.StripePaymentIntentRetriever intentRetriever;
    private StripeCheckoutGateway gateway;

    @BeforeEach
    void setUp() {
        properties = mock(StripeGatewayProperties.class);
        when(properties.isEnabled()).thenReturn(true);
        when(properties.getSecretKey()).thenReturn(SECRET);

        retriever = mock(StripeCheckoutGateway.StripeSessionRetriever.class);
        expirer = mock(StripeCheckoutGateway.StripeSessionExpirer.class);
        intentRetriever = mock(
                StripeCheckoutGateway.StripePaymentIntentRetriever.class);

        gateway = new StripeCheckoutGateway(
                properties,
                mock(StripeCheckoutGateway.StripeSessionCreator.class),
                mock(StripeCheckoutGateway.StripeSessionLister.class),
                retriever,
                intentRetriever,
                mock(StripeCheckoutGateway.StripeChargeRetriever.class),
                mock(StripeCheckoutGateway.StripeRefundLister.class),
                expirer);
    }

    @Test
    void expiresOpenUnpaidSession() throws StripeException {
        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("open", "unpaid"));

        when(expirer.expire(SECRET, SESSION_ID))
                .thenReturn(session("expired", "unpaid"));

        var result = expire();

        assertEquals(SESSION_ID, result.sessionId());
        assertEquals("expired", result.status());
        assertEquals("unpaid", result.paymentStatus());
        assertNull(result.checkoutUrl());

        verify(expirer).expire(SECRET, SESSION_ID);
        verifyNoInteractions(intentRetriever);
    }

    @Test
    void alreadyExpiredSessionDoesNotRepeatExpiration()
            throws StripeException {

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("expired", "unpaid"));

        assertEquals("expired", expire().status());
        verifyNoInteractions(expirer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"paid", "unpaid"})
    void completedSessionIsNeverExpired(String paymentStatus)
            throws StripeException {

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("complete", paymentStatus));

        var result = expire();

        assertEquals("complete", result.status());
        assertEquals(paymentStatus, result.paymentStatus());
        verifyNoInteractions(expirer, intentRetriever);
    }

    @Test
    void concurrentCompletionReturnsFreshPaidState()
            throws StripeException {

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("open", "unpaid"),
                        session("complete", "paid"));

        when(expirer.expire(SECRET, SESSION_ID))
                .thenThrow(mock(StripeException.class));

        assertEquals("paid", expire().paymentStatus());

        verify(retriever, times(2)).retrieve(SECRET, SESSION_ID);
        verify(expirer).expire(SECRET, SESSION_ID);
    }

    @Test
    void unresolvedExpirationPreservesPayment()
            throws StripeException {

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("open", "unpaid"));

        when(expirer.expire(SECRET, SESSION_ID))
                .thenThrow(mock(StripeException.class));

        assertThrows(IllegalStateException.class, this::expire);
        verifyNoInteractions(intentRetriever);
    }

    @Test
    void mismatchedPaymentIdentityPreventsExpiration()
            throws StripeException {

        Session invalid = session("open", "unpaid");
        invalid.setClientReferenceId("another-payment");

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(invalid);

        assertThrows(IllegalStateException.class, this::expire);
        verifyNoInteractions(expirer, intentRetriever);
    }

    @Test
    void mismatchedExpiryResponseIsRejected()
            throws StripeException {

        Session invalid = session("expired", "unpaid");
        invalid.setAmountTotal(9999L);

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(session("open", "unpaid"));

        when(expirer.expire(SECRET, SESSION_ID))
                .thenReturn(invalid);

        assertThrows(IllegalStateException.class, this::expire);
    }

    @Test
    void canceledUnfundedIntentAllowsExpiration()
            throws StripeException {

        stubExpiredSessionWithIntent();

        when(intentRetriever.retrieve(SECRET, INTENT_ID))
                .thenReturn(canceledIntent());

        assertEquals("expired", expire().status());
        verify(intentRetriever).retrieve(SECRET, INTENT_ID);
        verifyNoInteractions(expirer);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "succeeded", "processing", "requires_capture",
            "requires_payment_method", "requires_action"
    })
    void nonCanceledIntentIsRejected(String status)
            throws StripeException {

        stubExpiredSessionWithIntent();

        PaymentIntent intent = canceledIntent();
        intent.setStatus(status);

        when(intentRetriever.retrieve(SECRET, INTENT_ID))
                .thenReturn(intent);

        assertThrows(IllegalStateException.class, this::expire);
        verifyNoInteractions(expirer);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "received", "capturable", "charge", "amount",
            "currency", "identity", "canceledAt"
    })
    void unsafeCanceledIntentIsRejected(String field)
            throws StripeException {

        stubExpiredSessionWithIntent();

        PaymentIntent intent = canceledIntent();

        switch (field) {
            case "received" -> intent.setAmountReceived(100L);
            case "capturable" -> intent.setAmountCapturable(100L);
            case "charge" -> intent.setLatestCharge("ch_test123");
            case "amount" -> intent.setAmount(9999L);
            case "currency" -> intent.setCurrency("eur");
            case "identity" -> intent.setId("pi_other");
            case "canceledAt" -> intent.setCanceledAt(null);
            default -> throw new IllegalArgumentException(field);
        }

        when(intentRetriever.retrieve(SECRET, INTENT_ID))
                .thenReturn(intent);

        assertThrows(IllegalStateException.class, this::expire);
    }

    @Test
    void disabledGatewayPreventsExpiration() {
        when(properties.isEnabled()).thenReturn(false);

        assertThrows(IllegalStateException.class, this::expire);
        verifyNoInteractions(retriever, expirer, intentRetriever);
    }

    private PaymentCheckoutGateway.RecoveredCheckoutSession expire() {
        return gateway.expireCheckoutSession(
                SESSION_ID, PAYMENT_ID, AMOUNT, "USD");
    }

    private Session session(String status, String paymentStatus) {
        Session session = new Session();
        session.setId(SESSION_ID);
        session.setClientReferenceId(PAYMENT_ID);
        session.setAmountTotal(10000L);
        session.setCurrency("usd");
        session.setMode("payment");
        session.setStatus(status);
        session.setPaymentStatus(paymentStatus);
        session.setCreated(1700000000L);
        return session;
    }

    private PaymentIntent canceledIntent() {
        PaymentIntent intent = new PaymentIntent();
        intent.setId(INTENT_ID);
        intent.setStatus("canceled");
        intent.setAmount(10000L);
        intent.setCurrency("usd");
        intent.setAmountReceived(0L);
        intent.setAmountCapturable(0L);
        intent.setCanceledAt(1700000100L);
        return intent;
    }

    private void stubExpiredSessionWithIntent()
            throws StripeException {

        Session expired = session("expired", "unpaid");
        expired.setPaymentIntent(INTENT_ID);

        when(retriever.retrieve(SECRET, SESSION_ID))
                .thenReturn(expired);
    }
}