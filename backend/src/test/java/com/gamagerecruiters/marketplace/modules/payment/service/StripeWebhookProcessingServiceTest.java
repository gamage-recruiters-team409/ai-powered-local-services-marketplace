package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.gamagerecruiters.marketplace.modules.payment.gateway.StripeCheckoutGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.StripeWebhookVerifier;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.checkout.Session;

/**
 * Unit tests for authenticated Stripe webhook processing.
 *
 * <p>All Stripe events and downstream services are mocked.
 * No network, MongoDB, or Docker connection is required.</p>
 */
class StripeWebhookProcessingServiceTest {

    private StripeWebhookVerifier verifier;
    private StripeCheckoutGateway paymentMethodGateway;
    private StripeWebhookEventRegistrationService registrationService;
    private StripeWebhookTransactionService transactionService;
    private StripeWebhookProcessingService service;

    @BeforeEach
    void setUp() {
        verifier = mock(StripeWebhookVerifier.class);
        paymentMethodGateway = mock(StripeCheckoutGateway.class);
        registrationService =
                mock(StripeWebhookEventRegistrationService.class);
        transactionService =
                mock(StripeWebhookTransactionService.class);

        service = new StripeWebhookProcessingService(
                verifier, registrationService, transactionService);
        service.setPaymentMethodGateway(paymentMethodGateway);
    }

    private Event mockEvent(String type, Session session)
            throws Exception {

        Event event = mock(Event.class);

        when(event.getId()).thenReturn("evt_test_123");
        when(event.getType()).thenReturn(type);

        if (session != null) {
            EventDataObjectDeserializer deserializer =
                    mock(EventDataObjectDeserializer.class);

            when(deserializer.getObject())
                    .thenReturn(Optional.of(session));

            when(event.getDataObjectDeserializer())
                    .thenReturn(deserializer);
        }

        when(verifier.verify(anyString(), anyString()))
                .thenReturn(event);

        return event;
    }

    private Session paidSession() {
        Session session = mock(Session.class);

        when(session.getPaymentStatus()).thenReturn("paid");
        when(session.getId()).thenReturn("cs_test_123");
        when(session.getPaymentIntent()).thenReturn("pi_test123");
        when(session.getClientReferenceId()).thenReturn("pay_123");
        when(session.getCurrency()).thenReturn("usd");
        when(session.getAmountTotal()).thenReturn(10000L);

        return session;
    }

    @Test
    void validPaidSessionIsRegisteredAndCaptured() throws Exception {
        mockEvent("checkout.session.completed", paidSession());
        when(paymentMethodGateway.resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD"))
                .thenReturn("CARD");
        when(transactionService.captureVerifiedPayment(
                anyString(), anyString(), anyString(),
                anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(true);

        assertTrue(service.process("raw-payload", "signature"));

        InOrder order = inOrder(transactionService, paymentMethodGateway);
        order.verify(transactionService).captureVerifiedPayment(
                eq("evt_test_123"), eq("pay_123"), eq("cs_test_123"),
                eq("pi_test123"), eq(new BigDecimal("100.00")), eq("USD"));
        order.verify(paymentMethodGateway).resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD");
        order.verify(transactionService).enrichCapturedPaymentMethod(
                "pay_123", "cs_test_123", "pi_test123", "CARD");
    }
    @Test
    void missingPaymentMethodDoesNotPreventCapture() throws Exception {
        mockEvent("checkout.session.completed", paidSession());
        when(paymentMethodGateway.resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD"))
                .thenReturn(null);
        when(transactionService.captureVerifiedPayment(
                anyString(), anyString(), anyString(),
                anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(true);

        assertTrue(service.process("raw-payload", "signature"));

        verify(transactionService).captureVerifiedPayment(
                eq("evt_test_123"), eq("pay_123"), eq("cs_test_123"),
                eq("pi_test123"), eq(new BigDecimal("100.00")), eq("USD"));
        verify(transactionService, never()).enrichCapturedPaymentMethod(
                anyString(), anyString(), anyString(), anyString());
    }
    @Test
    void metadataRetrievalFailureDoesNotPreventSuccessfulCapture()
            throws Exception {
        mockEvent("checkout.session.completed", paidSession());
        when(transactionService.captureVerifiedPayment(
                anyString(), anyString(), anyString(),
                anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(true);
        when(paymentMethodGateway.resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD"))
                .thenThrow(new IllegalStateException("Stripe metadata unavailable"));

        assertTrue(service.process("raw-payload", "signature"));

        verify(transactionService).captureVerifiedPayment(
                eq("evt_test_123"), eq("pay_123"), eq("cs_test_123"),
                eq("pi_test123"), eq(new BigDecimal("100.00")), eq("USD"));
        verify(transactionService, never()).enrichCapturedPaymentMethod(
                anyString(), anyString(), anyString(), anyString());
    }
    @Test
    void unsupportedEventTypeIsIgnored() throws Exception {
        mockEvent("customer.created", null);

        assertFalse(service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void unpaidCheckoutSessionIsNotCaptured() throws Exception {
        Session session = paidSession();
        when(session.getPaymentStatus()).thenReturn("unpaid");

        mockEvent("checkout.session.completed", session);

        assertFalse(service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void missingPaymentReferenceIsRejected() throws Exception {
        Session session = paidSession();
        when(session.getClientReferenceId()).thenReturn(null);

        mockEvent("checkout.session.completed", session);

        assertThrows(IllegalStateException.class,
                () -> service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void missingAmountIsRejected() throws Exception {
        Session session = paidSession();
        when(session.getAmountTotal()).thenReturn(null);

        mockEvent("checkout.session.completed", session);

        assertThrows(IllegalStateException.class,
                () -> service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void unsupportedCurrencyIsRejected() throws Exception {
        Session session = paidSession();
        when(session.getCurrency()).thenReturn("JPY");

        mockEvent("checkout.session.completed", session);

        assertThrows(IllegalStateException.class,
                () -> service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void asynchronousSuccessfulPaymentIsCaptured() throws Exception {
        mockEvent(
                "checkout.session.async_payment_succeeded",
                paidSession());

        when(transactionService.captureVerifiedPayment(
                anyString(), anyString(), anyString(),
                anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(true);

        assertTrue(service.process("raw-payload", "signature"));

        verify(registrationService).register(any(Event.class));
        verify(transactionService).captureVerifiedPayment(
                eq("evt_test_123"),
                eq("pay_123"),
                eq("cs_test_123"),
                eq("pi_test123"),
                eq(new BigDecimal("100.00")),
                eq("USD"));
    }

    /**
     * A paid session without a PaymentIntent must not initiate
     * financial processing.
     */
    @Test
    void missingPaymentIntentIsRejected() throws Exception {
        Session session = paidSession();
        when(session.getPaymentIntent()).thenReturn(null);

        mockEvent("checkout.session.completed", session);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> service.process("raw-payload", "signature"));

        assertEquals(
                "Stripe PaymentIntent ID is missing",
                exception.getMessage());

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void blankPaymentIntentIsRejected() throws Exception {
        Session session = paidSession();
        when(session.getPaymentIntent()).thenReturn("   ");

        mockEvent("checkout.session.completed", session);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> service.process("raw-payload", "signature"));

        assertEquals(
                "Stripe PaymentIntent ID is missing",
                exception.getMessage());

        verifyNoInteractions(registrationService, transactionService);
    }

    @Test
    void invalidPaymentIntentFormatIsRejected() throws Exception {

        // Reject other Stripe object types and malformed references.
        String[] invalidReferences = {
                "cs_test123",
                "ch_test123",
                "pi_",
                "pi_invalid-value",
                "pi_invalid value",
                "PI_test123"
        };

        for (String reference : invalidReferences) {
            Session session = paidSession();
            when(session.getPaymentIntent()).thenReturn(reference);

            mockEvent("checkout.session.completed", session);

            IllegalStateException exception = assertThrows(
                    IllegalStateException.class,
                    () -> service.process("raw-payload", "signature"));

            assertEquals(
                    "Invalid Stripe PaymentIntent ID",
                    exception.getMessage());

            verifyNoInteractions(
                    registrationService,
                    transactionService);
        }
    }

    @Test
    void duplicateCaptureRemainsIdempotentWhenMetadataRetrievalFails()
            throws Exception {
        mockEvent("checkout.session.completed", paidSession());

        when(transactionService.captureVerifiedPayment(
                eq("evt_test_123"),
                eq("pay_123"),
                eq("cs_test_123"),
                eq("pi_test123"),
                eq(new BigDecimal("100.00")),
                eq("USD")))
                .thenReturn(false);

        when(paymentMethodGateway.resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD"))
                .thenThrow(new IllegalStateException(
                        "Stripe metadata retrieval timed out"));

        assertFalse(service.process("raw-payload", "signature"));

        verify(registrationService).register(any(Event.class));
        verify(transactionService, times(1)).captureVerifiedPayment(
                eq("evt_test_123"),
                eq("pay_123"),
                eq("cs_test_123"),
                eq("pi_test123"),
                eq(new BigDecimal("100.00")),
                eq("USD"));
        verify(paymentMethodGateway).resolveCapturedPaymentMethod(
                "pi_test123", new BigDecimal("100.00"), "USD");
        verify(transactionService, never()).enrichCapturedPaymentMethod(
                anyString(), anyString(), anyString(), anyString());
    }
    @Test
    void invalidSignatureStopsProcessing() throws Exception {
        when(verifier.verify(anyString(), anyString()))
                .thenThrow(new SignatureVerificationException(
                        "Invalid signature", "sig_header"));

        assertThrows(SignatureVerificationException.class,
                () -> service.process("raw-payload", "signature"));

        verifyNoInteractions(registrationService, transactionService);
    }

    private static final String VERSION_MISMATCH_PAYLOAD = """
            {
              "id": "evt_test_123",
              "type": "checkout.session.completed",
              "api_version": "2026-11-18.endive",
              "data": {
                "object": {
                  "object": "checkout.session",
                  "id": "cs_test_123",
                  "status": "complete",
                  "mode": "payment",
                  "payment_status": "paid",
                  "payment_intent": "pi_test123",
                  "client_reference_id": "pay_123",
                  "currency": "lkr",
                  "amount_total": 1950000
                }
              }
            }
            """;

    private Event incompatibleEvent() throws Exception {
        Event event = mockEvent(
                "checkout.session.completed", null);

        when(event.getApiVersion())
                .thenReturn("2026-11-18.endive");

        EventDataObjectDeserializer deserializer =
                mock(EventDataObjectDeserializer.class);

        when(deserializer.getObject())
                .thenReturn(Optional.empty());

        when(event.getDataObjectDeserializer())
                .thenReturn(deserializer);

        return event;
    }

    @Test
    void authenticatedVersionMismatchSupportsCapture()
            throws Exception {

        Event event = incompatibleEvent();

        when(transactionService.captureVerifiedPayment(
                "evt_test_123", "pay_123", "cs_test_123",
                "pi_test123", new BigDecimal("19500.00"), "LKR"))
                .thenReturn(true);

        assertTrue(service.process(
                VERSION_MISMATCH_PAYLOAD, "signature"));

        verify(registrationService).register(event);

        verify(transactionService).captureVerifiedPayment(
                "evt_test_123", "pay_123", "cs_test_123",
                "pi_test123", new BigDecimal("19500.00"), "LKR");
    }

    @Test
    void incompatibleUnpaidSessionDoesNotCapture()
            throws Exception {

        incompatibleEvent();

        assertFalse(service.process(
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"paid\"", "\"unpaid\""),
                "signature"));

        verifyNoInteractions(
                registrationService, transactionService);
    }

    @Test
    void incompatibleMalformedFinancialFieldsAreRejected()
            throws Exception {

        incompatibleEvent();

        String[] invalidPayloads = {
                VERSION_MISMATCH_PAYLOAD.replace(
                        "1950000", "\"1950000\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "1950000", "-1"),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "1950000", "1950000.5"),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"lkr\"", "\"jpy\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"pi_test123\"", "\"ch_test123\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"pay_123\"", "null"),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"checkout.session\"", "\"charge\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"complete\"", "\"open\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"payment\"", "\"setup\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"evt_test_123\"", "\"evt_other\""),
                VERSION_MISMATCH_PAYLOAD.replace(
                        "\"amount_total\": 1950000",
                        "\"amount_total\": 1, \"amount_total\": 1950000")
        };

        for (String payload : invalidPayloads) {
            assertThrows(IllegalStateException.class,
                    () -> service.process(payload, "signature"));
        }

        verifyNoInteractions(
                registrationService, transactionService);
    }

    @Test
    void matchingVersionDeserializationFailureRemainsRejected()
            throws Exception {

        Event event = incompatibleEvent();

        when(event.getApiVersion())
                .thenReturn(com.stripe.Stripe.API_VERSION);

        assertThrows(IllegalStateException.class,
                () -> service.process(
                        VERSION_MISMATCH_PAYLOAD, "signature"));

        verifyNoInteractions(
                registrationService, transactionService);
    }

    @Test
    void invalidSignatureCannotUseCompatibilityFallback()
            throws Exception {

        when(verifier.verify(anyString(), anyString()))
                .thenThrow(new SignatureVerificationException(
                        "Invalid signature", "signature"));

        assertThrows(SignatureVerificationException.class,
                () -> service.process(
                        VERSION_MISMATCH_PAYLOAD, "signature"));

        verifyNoInteractions(
                registrationService, transactionService);
    }
}
