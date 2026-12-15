package com.gamagerecruiters.marketplace.modules.payment.gateway;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.Objects;

import com.gamagerecruiters.marketplace.modules.payment.config.StripeGatewayProperties;
import com.stripe.StripeClient;
import com.stripe.model.Charge;
import com.stripe.model.Refund;
import com.stripe.param.RefundListParams;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeCollection;
import com.stripe.param.checkout.SessionListParams;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Stripe implementation of the hosted payment checkout gateway.
 *
 * <p>
 * This adapter creates Stripe Checkout Sessions only. It does not persist
 * payment records, confirm bookings, or process webhook notifications.
 * </p>
 */
@Component
public final class StripeCheckoutGateway implements PaymentCheckoutGateway {

    private final StripeGatewayProperties properties;
    private final StripeSessionCreator sessionCreator;
    private final StripeSessionLister sessionLister;
    private final StripeSessionRetriever sessionRetriever;
    private final StripePaymentIntentRetriever paymentIntentRetriever;
    private final StripeChargeRetriever chargeRetriever;
    private final StripeRefundLister refundLister;
    private final StripeSessionExpirer sessionExpirer;

    /**
     * Currencies supported by the current two-decimal Checkout adapter.
     * Creation, recovery and retrieval share this authoritative rule.
     */
    private static final Set<String> SUPPORTED_CURRENCIES =
            Set.of("USD", "EUR", "GBP", "LKR");

    /**
     * Resolves non-sensitive payment method metadata for an authenticated
     * paid Checkout event without changing capture eligibility.
     */
    public String resolveCapturedPaymentMethod(
            String intentId, BigDecimal amount, String currency) {

        if (intentId == null
                || !intentId.matches("pi_[A-Za-z0-9]+")
                || amount == null || amount.signum() <= 0
                || currency == null
                || !SUPPORTED_CURRENCIES.contains(currency.toUpperCase(Locale.ROOT))) {
            return null;
        }

        try {
            long minorUnits = amount.movePointRight(2).longValueExact();

            PaymentIntent intent = paymentIntentRetriever.retrieve(
                    properties.getSecretKey(), intentId);

            if (intent == null
                    || !intentId.equals(intent.getId())
                    || !"succeeded".equals(intent.getStatus())
                    || !Objects.equals(intent.getAmount(), minorUnits)
                    || !Objects.equals(intent.getAmountReceived(), minorUnits)
                    || !currency.equalsIgnoreCase(intent.getCurrency())) {
                return null;
            }

            String chargeId = intent.getLatestCharge();

            if (chargeId == null
                    || !chargeId.matches("ch_[A-Za-z0-9]+")) {
                return null;
            }

            Charge charge = chargeRetriever.retrieve(
                    properties.getSecretKey(), chargeId);

            if (charge == null
                    || !chargeId.equals(charge.getId())
                    || !intentId.equals(charge.getPaymentIntent())
                    || !"succeeded".equals(charge.getStatus())
                    || !Boolean.TRUE.equals(charge.getPaid())
                    || !Boolean.TRUE.equals(charge.getCaptured())
                    || !Objects.equals(charge.getAmount(), minorUnits)
                    || !Objects.equals(charge.getAmountCaptured(), minorUnits)
                    || !currency.equalsIgnoreCase(charge.getCurrency())) {
                return null;
            }

            var details = charge.getPaymentMethodDetails();
            String method = details == null ? null : details.getType();

            return method != null && method.matches("[a-zA-Z0-9_]{1,64}")
                    ? method.toUpperCase(Locale.ROOT) : null;

        } catch (StripeException | RuntimeException exception) {
            org.slf4j.LoggerFactory.getLogger(StripeCheckoutGateway.class)
                    .warn("Stripe payment method metadata unavailable");
            return null;
        }
    }

    private static final int METADATA_CONNECT_TIMEOUT_MS = 5_000;
    private static final int METADATA_READ_TIMEOUT_MS = 5_000;

    private static StripeClient metadataStripeClient(String secretKey) {
        return StripeClient.builder()
                .setApiKey(secretKey)
                .setConnectTimeout(METADATA_CONNECT_TIMEOUT_MS)
                .setReadTimeout(METADATA_READ_TIMEOUT_MS)
                .setMaxNetworkRetries(0)
                .build();
    }
    private static final int MAX_RECOVERY_PAGES = 20;
    private static final long RECOVERY_PAGE_SIZE = 100L;

    @Autowired
    public StripeCheckoutGateway(StripeGatewayProperties properties) {
        this(properties, (secretKey, params, options) ->
                new StripeClient(secretKey).checkout().sessions().create(params, options));
    }

    // Package-private constructor allows isolated tests without Stripe network calls.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator) {
        this(properties, sessionCreator, (secretKey, params) ->
                new StripeClient(secretKey).checkout().sessions().list(params));
    }

    // Injectable listing boundary for isolated recovery tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister) {

        this(properties, sessionCreator, sessionLister,
                (secretKey, sessionId) ->
                        new StripeClient(secretKey)
                                .checkout().sessions().retrieve(sessionId));
    }

    // Injectable retrieval boundary for isolated tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister,
            StripeSessionRetriever sessionRetriever) {

        this(properties, sessionCreator, sessionLister, sessionRetriever,
                (secretKey, intentId) ->
                        metadataStripeClient(secretKey)
                                .paymentIntents().retrieve(intentId));
    }

    // Injectable PaymentIntent retrieval for isolated verification tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister,
            StripeSessionRetriever sessionRetriever,
            StripePaymentIntentRetriever paymentIntentRetriever) {

        this(properties, sessionCreator, sessionLister,
                sessionRetriever, paymentIntentRetriever,
                (secretKey, chargeId) ->
                        metadataStripeClient(secretKey).charges().retrieve(chargeId));
    }

    // Injectable Charge retrieval boundary for reconciliation tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister,
            StripeSessionRetriever sessionRetriever,
            StripePaymentIntentRetriever paymentIntentRetriever,
            StripeChargeRetriever chargeRetriever) {

        this(properties, sessionCreator, sessionLister,
                sessionRetriever, paymentIntentRetriever, chargeRetriever,
                (secretKey, params) ->
                        new StripeClient(secretKey).refunds().list(params));
    }

    // Injectable refund listing boundary for isolated verification tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister,
            StripeSessionRetriever sessionRetriever,
            StripePaymentIntentRetriever paymentIntentRetriever,
            StripeChargeRetriever chargeRetriever,
            StripeRefundLister refundLister) {

        this(properties, sessionCreator, sessionLister,
                sessionRetriever, paymentIntentRetriever,
                chargeRetriever, refundLister,
                (secretKey, sessionId) ->
                        new StripeClient(secretKey)
                                .checkout().sessions().expire(sessionId));
    }

    // Injectable expiry boundary for isolated session lifecycle tests.
    StripeCheckoutGateway(
            StripeGatewayProperties properties,
            StripeSessionCreator sessionCreator,
            StripeSessionLister sessionLister,
            StripeSessionRetriever sessionRetriever,
            StripePaymentIntentRetriever paymentIntentRetriever,
            StripeChargeRetriever chargeRetriever,
            StripeRefundLister refundLister,
            StripeSessionExpirer sessionExpirer) {

        this.properties = Objects.requireNonNull(properties);
        this.sessionCreator = Objects.requireNonNull(sessionCreator);
        this.sessionLister = Objects.requireNonNull(sessionLister);
        this.sessionRetriever = Objects.requireNonNull(sessionRetriever);
        this.paymentIntentRetriever =
                Objects.requireNonNull(paymentIntentRetriever);
        this.chargeRetriever = Objects.requireNonNull(chargeRetriever);
        this.refundLister = Objects.requireNonNull(refundLister);
        this.sessionExpirer = Objects.requireNonNull(sessionExpirer);
    }

    @FunctionalInterface
    interface StripeSessionCreator {
        Session create(
                String secretKey,
                SessionCreateParams params,
                RequestOptions options) throws StripeException;
    }

    /**
     * Checks the configured Checkout adapter's currency capability
     * without submitting a Stripe request.
     */
    @Override
    public boolean supportsCurrency(String currency) {

        return currency != null
                && !currency.isBlank()
                && SUPPORTED_CURRENCIES.contains(
                        currency.trim().toUpperCase(Locale.ROOT));
    }

    @Override
    public CheckoutSession createCheckoutSession(
            String paymentId,
            BigDecimal amount,
            String currency,
            String successUrl,
            String cancelUrl) {

        if (!properties.isEnabled()) {
            throw new CheckoutNotSubmittedException("Stripe payment gateway is disabled.");
        }

        requireText(paymentId, "Payment ID");
        requireText(currency, "Currency");
        requireText(successUrl, "Success URL");
        requireText(cancelUrl, "Cancel URL");

        // Monetary validation occurs before any external request is submitted.
        // Confirmed pre-submission failures permit token-checked reservation release.
        if (amount == null || amount.signum() <= 0) {
            throw new CheckoutNotSubmittedException("Payment amount must be positive.");
        }

        // This initial adapter supports only two-decimal currencies.
        // Currency-specific conversion rules must be extended before
        // supporting zero-decimal or other special-case currencies.
        String normalizedCurrency = currency.trim().toUpperCase(java.util.Locale.ROOT);

        if (!supportsCurrency(normalizedCurrency)) {
            throw new CheckoutNotSubmittedException(
                    "Unsupported Stripe checkout currency.");
        }

        final long amountInMinorUnits;
        try {
            amountInMinorUnits = amount.movePointRight(2).longValueExact();
        } catch (ArithmeticException exception) {
            throw new CheckoutNotSubmittedException(
                    "Payment amount cannot be represented in minor units.",
                    exception);
        }

        if (amountInMinorUnits <= 0) {
            throw new CheckoutNotSubmittedException("Payment amount is too small.");
        }

        SessionCreateParams params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(successUrl)
                .setCancelUrl(cancelUrl)
                .setClientReferenceId(paymentId)
                .addLineItem(
                        SessionCreateParams.LineItem.builder()
                                .setQuantity(1L)
                                .setPriceData(
                                        SessionCreateParams.LineItem.PriceData.builder()
                                                .setCurrency(normalizedCurrency.toLowerCase(
                                                        java.util.Locale.ROOT))
                                                .setUnitAmount(amountInMinorUnits)
                                                .setProductData(
                                                        SessionCreateParams.LineItem.PriceData.ProductData
                                                                .builder()
                                                                .setName("Marketplace booking payment")
                                                                .build())
                                                .build())
                                .build())
                .build();

        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey("wp07-checkout-" + paymentId.trim())
                .build();

        try {
            Session session = sessionCreator.create(
                    properties.getSecretKey(), params, options);

            if (session == null
                    || session.getId() == null
                    || session.getId().isBlank()
                    || session.getUrl() == null
                    || session.getUrl().isBlank()) {
                throw new IllegalStateException(
                        "Stripe returned an incomplete checkout session.");
            }

            return new CheckoutSession(session.getId(), session.getUrl());

        } catch (StripeException exception) {
            // Do not expose gateway response bodies or credentials to callers.
            throw new IllegalStateException(
                    "Unable to create Stripe checkout session.",
                    exception);
        }
    }

    @FunctionalInterface
    interface StripeSessionRetriever {
        Session retrieve(
                String secretKey,
                String sessionId) throws StripeException;
    }


    @FunctionalInterface
    interface StripeSessionLister {
        StripeCollection<Session> list(
                String secretKey,
                SessionListParams params) throws StripeException;
    }

    /**
     * Searches existing Stripe sessions without creating a new session.
     * Incomplete or ambiguous searches fail closed.
     */
    @Override
    public Optional<RecoveredCheckoutSession> findCheckoutSession(
            String paymentId,
            BigDecimal amount,
            String currency,
            Instant reservedAt) {

        if (!properties.isEnabled()) {
            throw new IllegalStateException(
                    "Stripe checkout recovery is disabled.");
        }

        requireText(paymentId, "Payment ID");
        requireText(currency, "Currency");

        if (amount == null || amount.signum() <= 0
                || reservedAt == null
                || reservedAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException(
                    "Invalid checkout recovery parameters.");
        }

        String normalizedCurrency =
                currency.trim().toUpperCase(Locale.ROOT);

        if (!supportsCurrency(normalizedCurrency)) {
            throw new IllegalArgumentException(
                    "Unsupported checkout recovery currency.");
        }

        final long expectedMinorUnits;

        try {
            expectedMinorUnits =
                    amount.movePointRight(2).longValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Invalid checkout recovery amount.", exception);
        }

        // Include a small clock-skew allowance in the search window.
        long earliestCreated = Math.max(
                0L, reservedAt.getEpochSecond() - 300L);

        SessionListParams.Created created =
                SessionListParams.Created.builder()
                        .setGte(earliestCreated)
                        .build();

        Session matchingSession = null;
        String cursor = null;
        Set<String> seenSessionIds = new HashSet<>();

        try {
            for (int page = 0; page < MAX_RECOVERY_PAGES; page++) {

                SessionListParams.Builder builder =
                        SessionListParams.builder()
                                .setCreated(created)
                                .setLimit(RECOVERY_PAGE_SIZE);

                if (cursor != null) {
                    builder.setStartingAfter(cursor);
                }

                StripeCollection<Session> result =
                        sessionLister.list(
                                properties.getSecretKey(),
                                builder.build());

                if (result == null
                        || result.getData() == null
                        || result.getHasMore() == null) {
                    throw new IllegalStateException(
                            "Incomplete Stripe checkout recovery response.");
                }

                for (Session session : result.getData()) {

                    if (session == null
                            || session.getId() == null
                            || session.getId().isBlank()) {
                        throw new IllegalStateException(
                                "Invalid Stripe checkout search result.");
                    }

                    if (!seenSessionIds.add(session.getId())) {
                        throw new IllegalStateException(
                                "Repeated Stripe checkout search result.");
                    }

                    if (!paymentId.equals(
                            session.getClientReferenceId())) {
                        continue;
                    }

                    if (matchingSession != null) {
                        throw new IllegalStateException(
                                "Multiple Stripe sessions match the payment.");
                    }

                    validateRecoveredSession(
                            session,
                            expectedMinorUnits,
                            normalizedCurrency,
                            earliestCreated);

                    matchingSession = session;
                }

                if (!result.getHasMore()) {

                    if (matchingSession == null) {
                        return Optional.empty();
                    }

                    return Optional.of(
                            new RecoveredCheckoutSession(
                                    matchingSession.getId(),
                                    matchingSession.getUrl(),
                                    matchingSession.getStatus(),
                                    matchingSession.getPaymentStatus()));
                }

                if (result.getData().isEmpty()) {
                    throw new IllegalStateException(
                            "Invalid Stripe checkout pagination.");
                }

                cursor = result.getData()
                        .get(result.getData().size() - 1)
                        .getId();
            }

            throw new IllegalStateException(
                    "Stripe checkout recovery search limit exceeded.");

        } catch (StripeException exception) {
            throw new IllegalStateException(
                    "Unable to reconcile Stripe checkout session.",
                    exception);
        }
    }

    /**
     * Retrieves an existing Stripe Checkout Session using its persisted
     * gateway reference.
     *
     * <p>The returned session must belong to the expected internal
     * payment and match its trusted financial values. This operation
     * never creates a replacement session or confirms payment capture.</p>
     */
    @Override
    public RecoveredCheckoutSession retrieveCheckoutSession(
            String sessionId,
            String paymentId,
            BigDecimal amount,
            String currency) {

        if (!properties.isEnabled()) {
            throw new IllegalStateException(
                    "Stripe checkout retrieval is disabled.");
        }

        requireText(sessionId, "Checkout Session ID");
        requireText(paymentId, "Payment ID");
        requireText(currency, "Currency");

        if (!sessionId.startsWith("cs_")) {
            throw new IllegalArgumentException(
                    "Invalid Checkout Session reference.");
        }

        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Invalid checkout retrieval amount.");
        }

        String normalizedCurrency =
                currency.trim().toUpperCase(Locale.ROOT);

        if (!supportsCurrency(normalizedCurrency)) {

            throw new IllegalArgumentException(
                    "Unsupported checkout retrieval currency.");
        }

        final long expectedMinorUnits;

        try {
            expectedMinorUnits =
                    amount.movePointRight(2).longValueExact();

        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Invalid checkout retrieval amount.", exception);
        }

        if (expectedMinorUnits <= 0) {
            throw new IllegalArgumentException(
                    "Invalid checkout retrieval minor units.");
        }

        try {
            Session session = sessionRetriever.retrieve(
                    properties.getSecretKey(), sessionId);

            if (session == null
                    || !sessionId.equals(session.getId())
                    || !paymentId.equals(
                            session.getClientReferenceId())) {

                throw new IllegalStateException(
                        "Retrieved Stripe checkout identity mismatch.");
            }

            // Reuse existing financial and session-state validation.
            // Direct retrieval does not require a reservation search window.
            validateRecoveredSession(
                    session,
                    expectedMinorUnits,
                    normalizedCurrency,
                    0L);

            return new RecoveredCheckoutSession(
                    session.getId(),
                    "open".equals(session.getStatus())
                            ? session.getUrl() : null,
                    session.getStatus(),
                    session.getPaymentStatus());

        } catch (StripeException exception) {
            throw new IllegalStateException(
                    "Unable to retrieve Stripe checkout session.",
                    exception);
        }
    }

    /**
     * Validates financial identity and the supported session states.
     * Recovery never marks a payment as captured.
     */
    private static void validateRecoveredSession(
            Session session,
            long expectedMinorUnits,
            String expectedCurrency,
            long earliestCreated) {

        if (!session.getId().startsWith("cs_")
                || session.getAmountTotal() == null
                || session.getAmountTotal() != expectedMinorUnits
                || !expectedCurrency.equalsIgnoreCase(
                        session.getCurrency())
                || !"payment".equals(session.getMode())
                || session.getCreated() == null
                || session.getCreated() < earliestCreated) {

            throw new IllegalStateException(
                    "Recovered Stripe checkout details mismatch.");
        }

        String status = session.getStatus();
        String paymentStatus = session.getPaymentStatus();

        if ("open".equals(status)) {

            if (!"unpaid".equals(paymentStatus)
                    || session.getUrl() == null
                    || session.getUrl().isBlank()
                    || session.getExpiresAt() == null
                    || session.getExpiresAt()
                            <= Instant.now().getEpochSecond()) {

                throw new IllegalStateException(
                        "Recovered open checkout session is invalid.");
            }

            return;
        }

        if ("complete".equals(status)
                && ("paid".equals(paymentStatus)
                    || "unpaid".equals(paymentStatus))) {
            return;
        }

        throw new IllegalStateException(
                "Recovered checkout session requires manual reconciliation.");
    }

    /**
     * Expires an eligible unpaid Checkout Session after verifying its
     * financial identity. Concurrent completion is handled through
     * fresh gateway retrieval rather than assumed payment failure.
     */
    @Override
    public RecoveredCheckoutSession expireCheckoutSession(
            String sessionId,
            String paymentId,
            BigDecimal amount,
            String currency) {

        if (!properties.isEnabled()) {
            throw new IllegalStateException(
                    "Stripe checkout expiration is disabled.");
        }

        requireText(sessionId, "Checkout Session ID");
        requireText(paymentId, "Payment ID");
        requireText(currency, "Currency");

        if (!sessionId.startsWith("cs_")
                || amount == null
                || amount.signum() <= 0
                || !supportsCurrency(currency)) {

            throw new IllegalArgumentException(
                    "Invalid checkout expiration details.");
        }

        String normalizedCurrency =
                currency.trim().toUpperCase(Locale.ROOT);

        final long expectedMinorUnits;

        try {
            expectedMinorUnits =
                    amount.movePointRight(2).longValueExact();

        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Invalid checkout expiration amount.", exception);
        }

        try {
            Session session = sessionRetriever.retrieve(
                    properties.getSecretKey(), sessionId);

            validateExpirySession(
                    session, sessionId, paymentId,
                    expectedMinorUnits, normalizedCurrency);

            if ("open".equals(session.getStatus())) {

                try {
                    session = sessionExpirer.expire(
                            properties.getSecretKey(), sessionId);

                } catch (StripeException expiryException) {

                    // Expiration may race with successful checkout completion.
                    try {
                        session = sessionRetriever.retrieve(
                                properties.getSecretKey(), sessionId);

                    } catch (StripeException retrievalException) {
                        retrievalException.addSuppressed(expiryException);
                        throw retrievalException;
                    }
                }

                validateExpirySession(
                        session, sessionId, paymentId,
                        expectedMinorUnits, normalizedCurrency);

                if ("open".equals(session.getStatus())) {
                    throw new IllegalStateException(
                            "Stripe checkout expiration remains unresolved.");
                }
            }

            if ("expired".equals(session.getStatus())) {
                validateExpiredSessionPaymentIntent(
                        session, expectedMinorUnits, normalizedCurrency);
            }

            return new RecoveredCheckoutSession(
                    session.getId(),
                    null,
                    session.getStatus(),
                    session.getPaymentStatus());

        } catch (StripeException exception) {
            throw new IllegalStateException(
                    "Unable to resolve Stripe checkout expiration.",
                    exception);
        }
    }

    /**
     * Validates session identity and financial details before and after
     * expiration without treating expiration as proof of payment failure.
     */
    private static void validateExpirySession(
            Session session,
            String expectedSessionId,
            String expectedPaymentId,
            long expectedMinorUnits,
            String expectedCurrency) {

        if (session == null
                || !expectedSessionId.equals(session.getId())
                || !expectedPaymentId.equals(
                        session.getClientReferenceId())
                || session.getAmountTotal() == null
                || session.getAmountTotal() != expectedMinorUnits
                || !expectedCurrency.equalsIgnoreCase(
                        session.getCurrency())
                || !"payment".equals(session.getMode())
                || session.getCreated() == null
                || session.getCreated() <= 0) {

            throw new IllegalStateException(
                    "Stripe expiry session identity mismatch.");
        }

        String status = session.getStatus();
        String paymentStatus = session.getPaymentStatus();

        if (("open".equals(status) || "expired".equals(status))
                && "unpaid".equals(paymentStatus)) {
            return;
        }

        if ("complete".equals(status)
                && ("paid".equals(paymentStatus)
                    || "unpaid".equals(paymentStatus))) {
            return;
        }

        throw new IllegalStateException(
                "Stripe expiry session requires manual reconciliation.");
    }

    /**
     * Verifies that an expired Checkout Session has no associated
     * PaymentIntent or only a canceled intent without financial exposure.
     * Ambiguous or potentially funded intents require reconciliation.
     */
    private void validateExpiredSessionPaymentIntent(
            Session session,
            long expectedMinorUnits,
            String expectedCurrency) throws StripeException {

        String intentId = session.getPaymentIntent();

        if (intentId == null) {
            return;
        }

        if (!intentId.matches("pi_[A-Za-z0-9]+")) {
            throw new IllegalStateException(
                    "Invalid expired checkout PaymentIntent reference.");
        }

        PaymentIntent intent = paymentIntentRetriever.retrieve(
                properties.getSecretKey(), intentId);

        if (intent == null
                || !intentId.equals(intent.getId())
                || !"canceled".equals(intent.getStatus())
                || intent.getAmount() == null
                || intent.getAmount() != expectedMinorUnits
                || !expectedCurrency.equalsIgnoreCase(
                        intent.getCurrency())
                || !Long.valueOf(0L).equals(intent.getAmountReceived())
                || !Long.valueOf(0L).equals(intent.getAmountCapturable())
                || intent.getLatestCharge() != null
                || intent.getCanceledAt() == null
                || intent.getCanceledAt() <= 0) {

            throw new IllegalStateException(
                    "Expired checkout PaymentIntent requires reconciliation.");
        }
    }

    private static void requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }
    }

    /**
     * Independently verifies a completed and paid Checkout Session
     * against its successful Stripe PaymentIntent.
     *
     * No gateway mutation or local financial persistence is performed.
     * Unpaid sessions never authorize payment capture.
     */
    @Override
    public Optional<VerifiedCheckoutPayment> retrieveVerifiedPayment(
            String sessionId,
            String paymentId,
            BigDecimal amount,
            String currency) {

        if (!properties.isEnabled()) {
            throw new IllegalStateException(
                    "Stripe payment reconciliation is disabled.");
        }

        requireText(sessionId, "Checkout Session ID");
        requireText(paymentId, "Payment ID");
        requireText(currency, "Currency");

        if (!sessionId.startsWith("cs_")
                || amount == null
                || amount.signum() <= 0
                || !supportsCurrency(currency)) {

            throw new IllegalArgumentException(
                    "Invalid payment reconciliation details.");
        }

        String normalizedCurrency =
                currency.trim().toUpperCase(Locale.ROOT);

        final long expectedMinorUnits;

        try {
            expectedMinorUnits =
                    amount.movePointRight(2).longValueExact();

        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Invalid reconciliation amount.", exception);
        }

        try {
            Session session = sessionRetriever.retrieve(
                    properties.getSecretKey(), sessionId);

            if (session == null
                    || !sessionId.equals(session.getId())
                    || !paymentId.equals(session.getClientReferenceId())) {

                throw new IllegalStateException(
                        "Stripe reconciliation session identity mismatch.");
            }

            validateRecoveredSession(
                    session,
                    expectedMinorUnits,
                    normalizedCurrency,
                    0L);

            if (!"complete".equals(session.getStatus())
                    || !"paid".equals(session.getPaymentStatus())) {

                return Optional.empty();
            }

            String intentId = session.getPaymentIntent();

            if (intentId == null
                    || !intentId.matches("pi_[A-Za-z0-9]+")) {

                throw new IllegalStateException(
                        "Verified Stripe PaymentIntent reference is required.");
            }

            PaymentIntent intent = paymentIntentRetriever.retrieve(
                    properties.getSecretKey(), intentId);

            if (intent == null
                    || !intentId.equals(intent.getId())
                    || !"succeeded".equals(intent.getStatus())
                    || intent.getAmount() == null
                    || intent.getAmount() != expectedMinorUnits
                    || intent.getAmountReceived() == null
                    || intent.getAmountReceived() != expectedMinorUnits
                    || !normalizedCurrency.equalsIgnoreCase(
                            intent.getCurrency())) {

                throw new IllegalStateException(
                        "Stripe PaymentIntent verification failed.");
            }

            String chargeId = intent.getLatestCharge();

            if (chargeId == null
                    || !chargeId.matches("ch_[A-Za-z0-9]+")) {

                throw new IllegalStateException(
                        "Verified Stripe Charge reference is required.");
            }

            Charge charge = chargeRetriever.retrieve(
                    properties.getSecretKey(), chargeId);

            if (charge == null
                    || !chargeId.equals(charge.getId())
                    || !intentId.equals(charge.getPaymentIntent())
                    || !"succeeded".equals(charge.getStatus())
                    || !Boolean.TRUE.equals(charge.getPaid())
                    || !Boolean.TRUE.equals(charge.getCaptured())
                    || charge.getAmount() == null
                    || charge.getAmount() != expectedMinorUnits
                    || charge.getAmountCaptured() == null
                    || charge.getAmountCaptured() != expectedMinorUnits
                    || !normalizedCurrency.equalsIgnoreCase(
                            charge.getCurrency())
                    || charge.getAmountRefunded() == null
                    || charge.getAmountRefunded() != 0L
                    || !Boolean.FALSE.equals(charge.getRefunded())
                    || !Boolean.FALSE.equals(charge.getDisputed())) {

                throw new IllegalStateException(
                        "Stripe Charge is not eligible for payment reconciliation.");
            }

            // Reject payments with existing or uncertain external refund history.
            requireNoExternalRefunds(intentId);

            var methodDetails = charge.getPaymentMethodDetails();
            String paymentMethod = methodDetails == null
                    ? null : methodDetails.getType();

            if (paymentMethod != null) {
                paymentMethod = paymentMethod.matches("[a-zA-Z0-9_]{1,64}")
                        ? paymentMethod.toUpperCase(java.util.Locale.ROOT)
                        : null;
            }

            return Optional.of(new VerifiedCheckoutPayment(
                    sessionId,
                    paymentId,
                    intentId,
                    amount,
                    normalizedCurrency,
                    paymentMethod));

        } catch (StripeException exception) {
            throw new IllegalStateException(
                    "Unable to verify Stripe payment for reconciliation.",
                    exception);
        }
    }

    /**
     * Injectable read-only PaymentIntent retrieval boundary.
     */
    @FunctionalInterface
    interface StripePaymentIntentRetriever {

        PaymentIntent retrieve(
                String secretKey,
                String intentId) throws StripeException;
    }

    /**
     * Injectable read-only Charge retrieval boundary.
     */
    @FunctionalInterface
    interface StripeChargeRetriever {

        Charge retrieve(
                String secretKey,
                String chargeId) throws StripeException;
    }

    /**
     * Injectable read-only refund listing boundary.
     */
    @FunctionalInterface
    interface StripeRefundLister {

        StripeCollection<Refund> list(
                String secretKey,
                RefundListParams params) throws StripeException;
    }

    /**
     * Rejects automatic reconciliation when an external refund already
     * exists or the absence of refunds cannot be verified.
     *
     * This read-only check does not prevent concurrent external refunds.
     */
    private void requireNoExternalRefunds(String paymentIntentId)
            throws StripeException {

        if (paymentIntentId == null
                || !paymentIntentId.matches("pi_[A-Za-z0-9]+")) {

            throw new IllegalStateException(
                    "Valid Stripe PaymentIntent reference is required.");
        }

        RefundListParams params = RefundListParams.builder()
                .setPaymentIntent(paymentIntentId)
                .setLimit(1L)
                .build();

        StripeCollection<Refund> refunds = refundLister.list(
                properties.getSecretKey(), params);

        if (refunds == null
                || refunds.getData() == null
                || !Boolean.FALSE.equals(refunds.getHasMore())
                || !refunds.getData().isEmpty()) {

            throw new IllegalStateException(
                    "External Stripe refund history requires manual reconciliation.");
        }
    }

    /**
     * Stripe session expiration boundary for isolated lifecycle tests.
     */
    @FunctionalInterface
    interface StripeSessionExpirer {

        Session expire(
                String secretKey,
                String sessionId) throws StripeException;
    }
}
