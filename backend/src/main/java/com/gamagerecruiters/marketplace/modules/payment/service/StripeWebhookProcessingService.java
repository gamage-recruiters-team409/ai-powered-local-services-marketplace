package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.gateway.StripeWebhookVerifier;
import com.stripe.exception.SignatureVerificationException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stripe.Stripe;
import com.stripe.model.Event;
import com.stripe.model.StripeObject;
import com.stripe.model.checkout.Session;

/**
 * Validates authenticated Stripe Checkout events before financial processing.
 *
 * <p>Only signed events containing a paid Checkout Session are eligible
 * for capture. Unsupported event types are ignored without modifying
 * financial records.</p>
 */
@Service
public class StripeWebhookProcessingService {

    private static final Set<String> CAPTURE_EVENT_TYPES = Set.of(
            "checkout.session.completed",
            "checkout.session.async_payment_succeeded");

    private final StripeWebhookVerifier verifier;
    private final StripeWebhookEventRegistrationService registrationService;
    private final StripeWebhookTransactionService transactionService;

    private StripePaymentReconciliationService recurringReconciliation;

    private com.gamagerecruiters.marketplace.modules.payment.gateway.StripeCheckoutGateway
            paymentMethodGateway;

    @org.springframework.beans.factory.annotation.Autowired
    void setPaymentMethodGateway(
            com.gamagerecruiters.marketplace.modules.payment.gateway.StripeCheckoutGateway gateway) {
        this.paymentMethodGateway = java.util.Objects.requireNonNull(gateway);
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setRecurringReconciliation(
            StripePaymentReconciliationService reconciliation) {
        this.recurringReconciliation =
                java.util.Objects.requireNonNull(reconciliation);
    }

    public StripeWebhookProcessingService(
            StripeWebhookVerifier verifier,
            StripeWebhookEventRegistrationService registrationService,
            StripeWebhookTransactionService transactionService) {

        this.verifier = java.util.Objects.requireNonNull(verifier);
        this.registrationService =
                java.util.Objects.requireNonNull(registrationService);
        this.transactionService =
                java.util.Objects.requireNonNull(transactionService);
    }

    /**
     * Processes a raw Stripe webhook request after signature verification.
     *
     * @param rawPayload exact HTTP request body
     * @param signature Stripe-Signature header
     * @return true if a new payment capture was committed
     * @throws SignatureVerificationException if signature verification fails
     */
    public boolean process(String rawPayload, String signature)
            throws SignatureVerificationException {

        Event event = verifier.verify(rawPayload, signature);

        if (!CAPTURE_EVENT_TYPES.contains(event.getType())) {
            return false;
        }

        var deserializer = event.getDataObjectDeserializer();

        StripeObject stripeObject = deserializer.getObject()
                .orElseGet(() -> readCompatibleSession(event, rawPayload));

        if (!(stripeObject instanceof Session session)) {
            throw new IllegalStateException(
                    "Stripe webhook does not contain a Checkout Session");
        }

        if (!"paid".equals(session.getPaymentStatus())) {
            return false;
        }

        String eventId = requireText(event.getId(), "Stripe event ID");
        String sessionId = requireText(session.getId(), "Checkout Session ID");

        // Extract the PaymentIntent only from the authenticated,
        // paid Checkout Session. Never accept it from client input.
        String paymentIntentId = requireText(
                session.getPaymentIntent(), "Stripe PaymentIntent ID");

        if (!paymentIntentId.matches("pi_[A-Za-z0-9]+")) {
            throw new IllegalStateException(
                    "Invalid Stripe PaymentIntent ID");
        }
        String paymentId = requireText(
                session.getClientReferenceId(), "Payment reference");
        String currency = requireText(
                session.getCurrency(), "Checkout currency")
                .toUpperCase(Locale.ROOT);

        Long amountMinor = session.getAmountTotal();

        if (amountMinor == null || amountMinor <= 0) {
            throw new IllegalStateException(
                    "Stripe Checkout amount must be positive");
        }

        // Current gateway supports two-decimal currencies only.
        if (!Set.of("USD", "EUR", "GBP", "LKR").contains(currency)) {
            throw new IllegalStateException(
                    "Unsupported Stripe Checkout currency");
        }

        BigDecimal amount = BigDecimal.valueOf(
                amountMinor, 2);

        registrationService.register(event);

        // Capture and booking confirmation must complete before optional
        // Stripe metadata enrichment is attempted.
        boolean captured = transactionService.captureVerifiedPayment(
                eventId,
                paymentId,
                sessionId,
                paymentIntentId,
                amount,
                currency);

        if (paymentMethodGateway != null) {
            try {
                String paymentMethod =
                        paymentMethodGateway.resolveCapturedPaymentMethod(
                                paymentIntentId, amount, currency);
                if (paymentMethod != null && !paymentMethod.isBlank()) {
                    transactionService.enrichCapturedPaymentMethod(
                            paymentId, sessionId, paymentIntentId, paymentMethod);
                }
            } catch (RuntimeException enrichmentFailure) {
                // Optional metadata must never compromise verified capture.
            }
        }

        if (paymentId.startsWith("wp07-series-")
                && recurringReconciliation != null) {
            recurringReconciliation
                    .resumeCommittedRecurringRefunds(paymentId);
        }

        return captured;
    }

    /**
     * Reads only the required Checkout fields from an authenticated
     * event when the event API version differs from the SDK version.
     */
    private static Session readCompatibleSession(
            Event event, String rawPayload) {

        if (event.getApiVersion() == null
                || event.getApiVersion().isBlank()
                || Stripe.API_VERSION.equals(event.getApiVersion())) {
            throw new IllegalStateException(
                    "Unable to deserialize verified Stripe Checkout Session");
        }

        final JsonNode root;

        try {
            ObjectMapper mapper = new ObjectMapper()
                    .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature
                            .FAIL_ON_TRAILING_TOKENS);

            root = mapper.readTree(rawPayload);

        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Invalid authenticated Stripe event structure", exception);
        }

        if (root == null || !root.isObject()
                || !event.getId().equals(requiredJsonText(root, "id"))
                || !event.getType().equals(requiredJsonText(root, "type"))
                || !event.getApiVersion().equals(
                        requiredJsonText(root, "api_version"))) {
            throw new IllegalStateException(
                    "Authenticated Stripe event identity mismatch");
        }

        JsonNode object = root.path("data").path("object");

        if (!object.isObject()
                || !"checkout.session".equals(
                        requiredJsonText(object, "object"))) {
            throw new IllegalStateException(
                    "Stripe webhook does not contain a Checkout Session");
        }

        Session session = new Session();

        String sessionId = requiredJsonText(object, "id");

        if (!sessionId.matches("cs_[A-Za-z0-9_]+")) {
            throw new IllegalStateException(
                    "Invalid Stripe Checkout Session ID");
        }

        session.setId(sessionId);

        String paymentStatus = requiredJsonText(object, "payment_status");

        if (!Set.of("paid", "unpaid", "no_payment_required")
                .contains(paymentStatus)) {
            throw new IllegalStateException(
                    "Unsupported Stripe Checkout payment status");
        }

        session.setPaymentStatus(paymentStatus);

        if (!"paid".equals(paymentStatus)) {
            return session;
        }

        if (!"complete".equals(requiredJsonText(object, "status"))
                || !"payment".equals(requiredJsonText(object, "mode"))) {
            throw new IllegalStateException(
                    "Invalid paid Stripe Checkout Session state");
        }

        session.setPaymentIntent(
                requiredJsonText(object, "payment_intent"));

        session.setClientReferenceId(
                requiredJsonText(object, "client_reference_id"));

        session.setCurrency(
                requiredJsonText(object, "currency"));

        JsonNode amount = object.path("amount_total");

        if (!amount.isIntegralNumber()
                || !amount.canConvertToLong()
                || amount.longValue() <= 0) {
            throw new IllegalStateException(
                    "Invalid Stripe Checkout amount");
        }

        session.setAmountTotal(amount.longValue());

        return session;
    }

    private static String requiredJsonText(
            JsonNode object, String field) {

        JsonNode value = object.path(field);

        if (!value.isTextual()
                || value.textValue().isBlank()
                || !value.textValue().equals(value.textValue().trim())) {
            throw new IllegalStateException(
                    "Invalid authenticated Stripe field: " + field);
        }

        return value.textValue();
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is missing");
        }
        return value.trim();
    }
}