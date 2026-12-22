package com.gamagerecruiters.marketplace.modules.payment.gateway;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.gamagerecruiters.marketplace.modules.payment.config.StripeGatewayProperties;
import com.stripe.exception.InvalidRequestException;
import com.stripe.model.Charge;
import com.stripe.model.Refund;
import com.stripe.model.StripeCollection;
import com.stripe.model.PaymentIntent;
import com.stripe.model.checkout.Session;

/**
 * Verifies read-only Stripe payment reconciliation without network calls.
 */
class StripeVerifiedPaymentRetrievalTest {

    private static final String SESSION_ID = "cs_test_123";
    private static final String PAYMENT_ID = "payment-123";
    private static final String INTENT_ID = "pi_test123";
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    private Session session;
    private PaymentIntent intent;
    private Charge charge;
    private StripeCollection<Refund> refunds;
    private int refundReads;
    private boolean refundRetrievalFails;
    private int chargeReads;
    private boolean chargeRetrievalFails;
    private boolean intentRetrievalFails;
    private int sessionReads;
    private int intentReads;

    @BeforeEach
    void setUp() {
        session = new Session();
        session.setId(SESSION_ID);
        session.setClientReferenceId(PAYMENT_ID);
        session.setAmountTotal(10000L);
        session.setCurrency("usd");
        session.setMode("payment");
        session.setStatus("complete");
        session.setPaymentStatus("paid");
        session.setPaymentIntent(INTENT_ID);
        session.setCreated(Instant.now().minusSeconds(60).getEpochSecond());

        intent = new PaymentIntent();
        intent.setId(INTENT_ID);
        intent.setStatus("succeeded");
        intent.setAmount(10000L);
        intent.setAmountReceived(10000L);
        intent.setCurrency("usd");
        intent.setLatestCharge("ch_test123");

        charge = new Charge();
        charge.setId("ch_test123");
        charge.setPaymentIntent(INTENT_ID);
        charge.setStatus("succeeded");
        charge.setPaid(true);
        charge.setCaptured(true);
        charge.setAmount(10000L);
        charge.setAmountCaptured(10000L);
        charge.setCurrency("usd");
        charge.setAmountRefunded(0L);
        charge.setRefunded(false);
        charge.setDisputed(false);

        refunds = new StripeCollection<>();
        refunds.setData(java.util.List.of());
        refunds.setHasMore(false);

        refundReads = 0;
        refundRetrievalFails = false;

        chargeReads = 0;
        chargeRetrievalFails = false;
        intentRetrievalFails = false;

        sessionReads = 0;
        intentReads = 0;
    }

    @Test
    void retrievesVerifiedCapturedPayment() {
        var result = gateway(true).retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, "USD").orElseThrow();

        assertEquals(SESSION_ID, result.sessionId());
        assertEquals(PAYMENT_ID, result.paymentId());
        assertEquals(INTENT_ID, result.paymentIntentId());
        assertEquals(AMOUNT, result.amount());
        assertEquals("USD", result.currency());
        assertEquals(1, refundReads);
        assertEquals(1, sessionReads);
        assertEquals(1, intentReads);
        assertEquals(1, chargeReads);
    }

    @Test
    void completedUnpaidSessionDoesNotAuthorizeCapture() {
        session.setPaymentStatus("unpaid");

        assertTrue(gateway(true).retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, "USD").isEmpty());

        assertEquals(1, sessionReads);
        assertEquals(0, intentReads);
    }

    @Test
    void openUnpaidSessionDoesNotAuthorizeCapture() {
        session.setStatus("open");
        session.setPaymentStatus("unpaid");
        session.setUrl("https://checkout.stripe.com/test-session");
        session.setExpiresAt(
                Instant.now().plusSeconds(600).getEpochSecond());

        assertTrue(gateway(true).retrieveVerifiedPayment(
                SESSION_ID, PAYMENT_ID, AMOUNT, "USD").isEmpty());

        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMismatchedSessionId() {
        session.setId("cs_test_other");
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMismatchedInternalPaymentId() {
        session.setClientReferenceId("another-payment");
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMismatchedSessionAmount() {
        session.setAmountTotal(9999L);
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMismatchedSessionCurrency() {
        session.setCurrency("eur");
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMissingPaymentIntentReference() {
        session.setPaymentIntent(null);
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsInvalidPaymentIntentReference() {
        session.setPaymentIntent("invalid-reference");
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsMismatchedPaymentIntentId() {
        intent.setId("pi_other123");
        assertRejected();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "processing", "requires_payment_method",
            "requires_capture", "canceled"
    })
    void rejectsUnsuccessfulPaymentIntent(String status) {
        intent.setStatus(status);
        assertRejected();
    }

    @Test
    void rejectsMismatchedPaymentIntentAmount() {
        intent.setAmount(9999L);
        assertRejected();
    }

    @Test
    void rejectsInsufficientReceivedAmount() {
        intent.setAmountReceived(9999L);
        assertRejected();
    }

    @Test
    void rejectsExcessReceivedAmount() {
        intent.setAmountReceived(10001L);
        assertRejected();
    }

    @Test
    void rejectsMismatchedPaymentIntentCurrency() {
        intent.setCurrency("eur");
        assertRejected();
    }

    @Test
    void rejectsMissingPaymentIntentResponse() {
        intent = null;
        assertRejected();
    }

    @Test
    void rejectsMissingSessionResponse() {
        session = null;
        assertRejected();
        assertEquals(0, intentReads);
    }

    @Test
    void disabledGatewayDoesNotMakeExternalRequests() {
        assertThrows(IllegalStateException.class,
                () -> gateway(false).retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID, AMOUNT, "USD"));

        assertEquals(0, sessionReads);
        assertEquals(0, intentReads);
    }

    @Test
    void rejectsUnsupportedCurrencyBeforeRetrieval() {
        assertThrows(IllegalArgumentException.class,
                () -> gateway(true).retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID, AMOUNT, "JPY"));

        assertEquals(0, sessionReads);
    }

    @Test
    void rejectsFractionalMinorUnitsBeforeRetrieval() {
        assertThrows(IllegalArgumentException.class,
                () -> gateway(true).retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID,
                        new BigDecimal("100.001"), "USD"));

        assertEquals(0, sessionReads);
    }

    @Test
    void paymentIntentRetrievalFailureDoesNotAuthorizeCapture() {
        StripeCheckoutGateway gateway = new StripeCheckoutGateway(
                properties(true),
                (key, params, options) -> {
                    throw new AssertionError("Unexpected session creation");
                },
                (key, params) -> {
                    throw new AssertionError("Unexpected session listing");
                },
                (key, id) -> session,
                (key, id) -> {
                    throw new InvalidRequestException(
                            "Sensitive gateway details",
                            "id", "req_test_123", null, 400, null);
                });

        var exception = assertThrows(IllegalStateException.class,
                () -> gateway.retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID, AMOUNT, "USD"));

        assertEquals(
                "Unable to verify Stripe payment for reconciliation.",
                exception.getMessage());
        assertNotNull(exception.getCause());
    }

    @Test
    void rejectsMissingChargeReference() {
        intent.setLatestCharge((String) null);
        assertRejected();
        assertEquals(0, chargeReads);
    }

    @Test
    void rejectsMismatchedChargeId() {
        charge.setId("ch_other123");
        assertRejected();
    }

    @Test
    void rejectsMismatchedChargePaymentIntent() {
        charge.setPaymentIntent("pi_other123");
        assertRejected();
    }

    @Test
    void rejectsUnsuccessfulCharge() {
        charge.setStatus("failed");
        assertRejected();
    }

    @Test
    void rejectsUnpaidCharge() {
        charge.setPaid(false);
        assertRejected();
    }

    @Test
    void rejectsUncapturedCharge() {
        charge.setCaptured(false);
        assertRejected();
    }

    @Test
    void rejectsMismatchedChargeAmount() {
        charge.setAmount(9000L);
        assertRejected();
    }

    @Test
    void rejectsInsufficientCapturedAmount() {
        charge.setAmountCaptured(9000L);
        assertRejected();
    }

    @Test
    void rejectsMismatchedChargeCurrency() {
        charge.setCurrency("eur");
        assertRejected();
    }

    @Test
    void rejectsPartiallyRefundedCharge() {
        charge.setAmountRefunded(1000L);
        assertRejected();
    }

    @Test
    void rejectsFullyRefundedCharge() {
        charge.setAmountRefunded(10000L);
        charge.setRefunded(true);
        assertRejected();
    }

    @Test
    void rejectsDisputedCharge() {
        charge.setDisputed(true);
        assertRejected();
    }

    @Test
    void rejectsMissingChargeResponse() {
        charge = null;
        assertRejected();
    }

    @Test
    void rejectsUnknownChargeRefundState() {
        charge.setAmountRefunded(null);
        assertRejected();
    }

    @Test
    void rejectsUnknownChargeDisputeState() {
        charge.setDisputed(null);
        assertRejected();
    }

    @Test
    void chargeRetrievalFailureDoesNotAuthorizeCapture() {
        chargeRetrievalFails = true;

        assertRejected();

        assertEquals(1, chargeReads);
    }

    private void assertRejected() {
        assertThrows(IllegalStateException.class,
                () -> gateway(true).retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID, AMOUNT, "USD"));
    }

    @Test
    void resolvesVerifiedCardPaymentMethod() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);

        assertEquals("CARD", gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void resolvesNonCardPaymentMethodWithoutHardcoding() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("link");
        charge.setPaymentMethodDetails(details);

        assertEquals("LINK", gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void missingPaymentMethodMetadataReturnsNull() {
        charge.setPaymentMethodDetails(null);

        org.junit.jupiter.api.Assertions.assertNull(gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void mismatchedAmountDoesNotExposePaymentMethod() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);

        org.junit.jupiter.api.Assertions.assertNull(gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("99.00"), "USD"));
    }

    @Test
    void mismatchedPaymentIntentOriginalAmountReturnsNull() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);
        intent.setAmount(11000L);

        assertNull(gateway(true).resolveCapturedPaymentMethod(
                intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void mismatchedChargeOriginalAmountReturnsNull() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);
        charge.setAmount(11000L);

        assertNull(gateway(true).resolveCapturedPaymentMethod(
                intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void paymentIntentRetrievalFailureReturnsNullForMethodLookup() {
        intentRetrievalFails = true;

        assertNull(gateway(true).resolveCapturedPaymentMethod(
                intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void chargeRetrievalFailureReturnsNullForMethodLookup() {
        chargeRetrievalFails = true;

        assertNull(gateway(true).resolveCapturedPaymentMethod(
                intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void mismatchedCurrencyDoesNotExposePaymentMethod() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);

        org.junit.jupiter.api.Assertions.assertNull(gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "EUR"));
    }

    @Test
    void uncapturedChargeDoesNotExposePaymentMethod() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("card");
        charge.setPaymentMethodDetails(details);
        charge.setCaptured(false);

        org.junit.jupiter.api.Assertions.assertNull(gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    @Test
    void invalidPaymentMethodMetadataReturnsNull() {
        var details = new Charge.PaymentMethodDetails();
        details.setType("invalid method!");
        charge.setPaymentMethodDetails(details);

        org.junit.jupiter.api.Assertions.assertNull(gateway(true)
                .resolveCapturedPaymentMethod(
                        intent.getId(), new BigDecimal("100.00"), "USD"));
    }

    private StripeCheckoutGateway gateway(boolean enabled) {
        return new StripeCheckoutGateway(
                properties(enabled),
                (key, params, options) -> {
                    throw new AssertionError("Unexpected session creation");
                },
                (key, params) -> {
                    throw new AssertionError("Unexpected session listing");
                },
                (key, id) -> {
                    sessionReads++;
                    assertEquals(SESSION_ID, id);
                    return session;
                },
                (key, id) -> {
                    intentReads++;
                    assertEquals(INTENT_ID, id);
                    if (intentRetrievalFails) {
                        throw new InvalidRequestException(
                                "PaymentIntent retrieval failed",
                                null, null, null, 500, null);
                    }
                    return intent;
                },
                (key, id) -> {
                    chargeReads++;
                    assertEquals("ch_test123", id);
                    if (chargeRetrievalFails) {
                        throw new InvalidRequestException(
                                "Charge retrieval failed",
                                null, null, null, 500, null);
                    }

                    return charge;
                },
                (key, params) -> {
                    refundReads++;

                    assertEquals(INTENT_ID, params.getPaymentIntent());
                    assertEquals(1L, params.getLimit());

                    if (refundRetrievalFails) {
                        throw new InvalidRequestException(
                                "Refund retrieval failed",
                                null, null, null, 500, null);
                    }

                    return refunds;
                });
    }

    private StripeGatewayProperties properties(boolean enabled) {
        return new StripeGatewayProperties(
                enabled,
                enabled ? "sk_test_dummy" : "",
                enabled ? "whsec_dummy" : "");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "pending", "succeeded", "failed",
            "canceled", "requires_action", "unknown"
    })
    void rejectsExistingExternalRefundRegardlessOfStatus(String status) {
        Refund refund = new Refund();
        refund.setId("re_test123");
        refund.setPaymentIntent(INTENT_ID);
        refund.setStatus(status);

        refunds.setData(java.util.List.of(refund));

        assertRejected();
        assertEquals(1, refundReads);
    }

    @Test
    void rejectsMissingRefundCollection() {
        refunds = null;

        assertRejected();
        assertEquals(1, refundReads);
    }

    @Test
    void rejectsMissingRefundCollectionData() {
        refunds.setData(null);

        assertRejected();
        assertEquals(1, refundReads);
    }

    @Test
    void rejectsIncompleteRefundCollection() {
        refunds.setHasMore(true);

        assertRejected();
        assertEquals(1, refundReads);
    }

    @Test
    void rejectsUnknownRefundPaginationState() {
        refunds.setHasMore(null);

        assertRejected();
        assertEquals(1, refundReads);
    }

    @Test
    void refundRetrievalFailureDoesNotAuthorizeCapture() {
        refundRetrievalFails = true;

        var exception = assertThrows(IllegalStateException.class,
                () -> gateway(true).retrieveVerifiedPayment(
                        SESSION_ID, PAYMENT_ID, AMOUNT, "USD"));

        assertEquals(
                "Unable to verify Stripe payment for reconciliation.",
                exception.getMessage());

        assertNotNull(exception.getCause());
        assertEquals(1, refundReads);
    }

    @Test
    void invalidChargePreventsRefundHistoryLookup() {
        charge.setDisputed(true);

        assertRejected();
        assertEquals(0, refundReads);
    }
}
