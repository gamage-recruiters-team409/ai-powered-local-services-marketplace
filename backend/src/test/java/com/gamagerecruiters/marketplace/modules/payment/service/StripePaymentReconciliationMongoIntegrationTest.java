package com.gamagerecruiters.marketplace.modules.payment.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentRefundGateway;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.*;
import com.gamagerecruiters.marketplace.modules.payment.repository.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.security.core.context.SecurityContextHolder;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacadeImpl;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingPaymentPolicy;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

/**
 * Verifies Stripe payment reconciliation using real MongoDB transactions
 * and deterministic gateway verification fixtures.
 */
@Tag("integration")
class StripePaymentReconciliationMongoIntegrationTest {

    private static MongoDBContainer mongo;

    private static String mongoUri;

    @BeforeAll
    static void startMongo() {
        mongoUri = System.getProperty("wp07.test.mongo.uri");

        if (mongoUri != null && !mongoUri.isBlank()) {
            return;
        }

        boolean skipDocker =
                Boolean.getBoolean("SKIP_DOCKER_TESTS")
                || "true".equalsIgnoreCase(
                        System.getenv("SKIP_DOCKER_TESTS"));

        org.junit.jupiter.api.Assumptions.assumeFalse(
                skipDocker,
                "Docker tests disabled and no explicit MongoDB test URI supplied");

        mongo = new MongoDBContainer("mongo:7.0");
        mongo.start();
        mongoUri = mongo.getReplicaSetUrl();
    }

    @AfterAll
    static void stopMongo() {
        if (mongo != null) {
            mongo.stop();
        }
    }

    private static final String PAYMENT_ID = "payment-001";
    private static final String CUSTOMER_ID = "customer-001";
    private static final String PROVIDER_ID = "provider-001";
    private static final String SESSION_ID = "cs_test_001";
    private static final String INTENT_ID = "pi_test001";
    private static final String CURRENCY = "LKR";

    private static final BigDecimal AMOUNT = new BigDecimal("5000.00");
    private static final BigDecimal COMMISSION_RATE = new BigDecimal("0.10");

    private static final Instant NOW = Instant.now();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recoveredPaymentConfirmsBookingAtomically() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context,
                    BookingStatus.AWAITING_PAYMENT,
                    NOW.plusSeconds(600));

            seedPayment(context, booking.getId(), AMOUNT);

            var service = reconciliationService(context);

            assertTrue(service.finalizeVerifiedPayment(verifiedPayment()));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            Booking confirmed = context.template()
                    .findById(booking.getId(), Booking.class);

            assertNotNull(payment);
            assertNotNull(confirmed);
            assertEquals(PaymentStatus.CAPTURED, payment.getStatus());
            assertEquals(INTENT_ID, payment.getGatewayPaymentIntentId());
            assertEquals("CARD", payment.getPaymentMethod());
            assertNotNull(payment.getPaidAt());
            assertEquals(BookingStatus.CONFIRMED, confirmed.getStatus());

            assertFalse(service.finalizeVerifiedPayment(verifiedPayment()));
        });
    }

    @Test
    void nullPaymentMethodPreservesExistingPaymentMethod() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context,
                    BookingStatus.AWAITING_PAYMENT,
                    NOW.plusSeconds(600));

            seedPayment(context, booking.getId(), AMOUNT);
            Payment initiated = context.template()
                    .findById(PAYMENT_ID, Payment.class);
            assertNotNull(initiated);
            initiated.setPaymentMethod("CARD");
            context.template().save(initiated);

            assertTrue(reconciliationService(context)
                    .finalizeVerifiedPayment(verifiedPayment(null)));

            Payment captured = context.template()
                    .findById(PAYMENT_ID, Payment.class);
            assertNotNull(captured);
            assertEquals(PaymentStatus.CAPTURED, captured.getStatus());
            assertEquals("CARD", captured.getPaymentMethod());
        });
    }

    @Test
    void expiredBookingRejectsCaptureAndRollsBackPayment() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context,
                    BookingStatus.EXPIRED,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            assertThrows(
                    StripePaymentReconciliationTransactionService.BookingConfirmationRejectedException.class,
                    () -> reconciliationService(context)
                            .finalizeVerifiedPayment(verifiedPayment()));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.INITIATED, payment.getStatus());
            assertNull(payment.getPaidAt());
            assertNull(payment.getGatewayPaymentIntentId());
            assertNull(payment.getReceiptReference());

            assertEquals(
                    BookingStatus.EXPIRED,
                    context.template()
                            .findById(booking.getId(), Booking.class)
                            .getStatus());
        });
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {
            "EXPIRED", "CANCELLED_BY_CUSTOMER", "CANCELLED_BY_PROVIDER"
    })
    void verifiedTerminalUnpaidCheckoutFinalizesLocalPayment(BookingStatus terminalStatus) {
        withDatabase(context -> {
            Booking booking = seedTerminalUnpaidBooking(
                    context,
                    terminalStatus,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            var service = reconciliationService(context);

            Payment eligible = service.requireCheckoutExpiryEligibility(
                    PAYMENT_ID);

            service.finalizeExpiredCheckout(
                    eligible,
                    new com.gamagerecruiters.marketplace.modules.payment.gateway
                            .PaymentCheckoutGateway.RecoveredCheckoutSession(
                                    SESSION_ID, null, "expired", "unpaid"));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.FAILED, payment.getStatus());
            assertEquals(SESSION_ID, payment.getGatewayRef());
            assertNull(payment.getPaidAt());
            assertNull(payment.getGatewayPaymentIntentId());
            assertNull(payment.getRefundReservationToken());
        });
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {
            "EXPIRED", "CANCELLED_BY_CUSTOMER", "CANCELLED_BY_PROVIDER"
    })
    void reservesTerminalUnpaidPaymentRefundAtomically(BookingStatus terminalStatus) {
        withDatabase(context -> {
            Booking booking = seedTerminalUnpaidBooking(
                    context,
                    terminalStatus,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            var service = reconciliationService(context);
            var refundService = createRefundService(context);

            RefundOperation operation = service.reserveExpiredPaymentRefund(
                    verifiedPayment(), refundService);

            assertNotNull(operation.getId());
            assertEquals(
                    RefundOperation.RefundStatus.PENDING,
                    operation.getStatus());

            assertEquals(
                    "expired-payment-refund:" + PAYMENT_ID,
                    operation.getIdempotencyKey());

            assertEquals(0, AMOUNT.compareTo(operation.getAmount()));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.REFUND_PENDING, payment.getStatus());
            assertEquals(INTENT_ID, payment.getGatewayPaymentIntentId());
            assertNotNull(payment.getPaidAt());
            assertEquals(
                    operation.getIdempotencyKey(),
                    payment.getRefundReservationToken());

            assertTrue(operation.getReservation()
                    .verifiedUnrecognizedEarnings());

            assertEquals(1L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(0L, context.template()
                    .count(new Query(), EarningsLedgerEntry.class));

            RefundOperation recovered =
                    service.recoverExpiredPaymentRefund(PAYMENT_ID);

            assertEquals(operation.getId(), recovered.getId());

            assertEquals(1L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(
                    terminalStatus,
                    context.template()
                            .findById(booking.getId(), Booking.class)
                            .getStatus());
        });
    }

    @Test
    void rejectsRefundReservationForNonExpiredBooking() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context,
                    BookingStatus.AWAITING_PAYMENT,
                    NOW.plusSeconds(600));

            seedPayment(context, booking.getId(), AMOUNT);

            var service = reconciliationService(context);
            var refundService = createRefundService(context);

            assertThrows(
                    IllegalStateException.class,
                    () -> service.reserveExpiredPaymentRefund(
                            verifiedPayment(), refundService));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.INITIATED, payment.getStatus());
            assertNull(payment.getPaidAt());
            assertNull(payment.getGatewayPaymentIntentId());
            assertNull(payment.getRefundReservationToken());

            assertEquals(0L, context.template()
                    .count(new Query(), RefundOperation.class));
        });
    }

    @Test
    void refundPersistenceFailureRollsBackPaymentCapture() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context,
                    BookingStatus.EXPIRED,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            var service = reconciliationService(context);
            var refundService = createRefundService(context);

            // Force a database-level rejection of the refund operation.
            context.template().getDb().runCommand(
                    new org.bson.Document(
                            "collMod", "payment_refund_operations")
                            .append("validator",
                                    new org.bson.Document(
                                            "idempotencyKey",
                                            new org.bson.Document(
                                                    "$ne",
                                                    "expired-payment-refund:" + PAYMENT_ID)))
                            .append("validationLevel", "strict")
                            .append("validationAction", "error"));

            assertThrows(
                    org.springframework.dao.DataAccessException.class,
                    () -> service.reserveExpiredPaymentRefund(
                            verifiedPayment(), refundService));

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.INITIATED, payment.getStatus());
            assertEquals(SESSION_ID, payment.getGatewayRef());
            assertNull(payment.getGatewayPaymentIntentId());
            assertNull(payment.getPaidAt());
            assertNull(payment.getReceiptReference());
            assertNull(payment.getRefundReservationToken());
            assertNull(payment.getRefundReservedAt());

            assertEquals(0, BigDecimal.ZERO.compareTo(
                    payment.getRefundedAmount()));

            assertEquals(0L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(0L, context.template()
                    .count(new Query(), EarningsLedgerEntry.class));

            assertEquals(
                    BookingStatus.EXPIRED,
                    context.template()
                            .findById(booking.getId(), Booking.class)
                            .getStatus());
        });
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {
            "EXPIRED", "CANCELLED_BY_CUSTOMER", "CANCELLED_BY_PROVIDER"
    })
    void executesTerminalUnpaidRefundAndPreventsDuplicateSubmission(BookingStatus terminalStatus) {
        withDatabase(context -> {
            Booking booking = seedTerminalUnpaidBooking(
                    context, terminalStatus,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            var reconciliation = reconciliationService(context);
            var refundService = createRefundService(context);

            RefundOperation reserved =
                    reconciliation.reserveExpiredPaymentRefund(
                            verifiedPayment(), refundService);

            var gateway = mock(PaymentRefundGateway.class);

            when(gateway.createRefund(
                    eq(reserved.getId()), eq(INTENT_ID),
                    eq(AMOUNT), eq(CURRENCY)))
                    .thenAnswer(invocation -> {
                        assertFalse(TransactionSynchronizationManager
                                .isActualTransactionActive());

                        assertFalse(TransactionSynchronizationManager
                                .hasResource(context.template()
                                        .getMongoDatabaseFactory()));

                        return new PaymentRefundGateway.RefundResult(
                                "re_test_expired001",
                                INTENT_ID,
                                AMOUNT,
                                CURRENCY,
                                PaymentRefundGateway.RefundStatus.SUCCEEDED);
                    });

            var execution = createExecutionService(
                    context, refundService, reconciliation, gateway);

            RefundOperation completed =
                    execution.executeReservedRefund(reserved.getId());

            assertEquals(
                    RefundOperation.RefundStatus.SUCCEEDED,
                    completed.getStatus());

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.REFUNDED, payment.getStatus());
            assertEquals(0, AMOUNT.compareTo(payment.getRefundedAmount()));
            assertNull(payment.getRefundReservationToken());
            assertNull(payment.getRefundReservedAt());

            RefundOperation retry =
                    execution.executeReservedRefund(reserved.getId());

            assertEquals(completed.getId(), retry.getId());
            assertEquals(completed.getStatus(), retry.getStatus());

            verify(gateway, times(1)).createRefund(
                    eq(reserved.getId()), eq(INTENT_ID),
                    eq(AMOUNT), eq(CURRENCY));

            assertEquals(1L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(0L, context.template()
                    .count(new Query(), EarningsLedgerEntry.class));

            assertEquals(
                    terminalStatus,
                    context.template()
                            .findById(booking.getId(), Booking.class)
                            .getStatus());
        });
    }

    @Test
    void uncertainGatewayFailurePreservesRefundReservation() {
        withDatabase(context -> {
            Booking booking = seedBooking(
                    context, BookingStatus.EXPIRED,
                    NOW.minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            var reconciliation = reconciliationService(context);
            var refundService = createRefundService(context);

            RefundOperation reserved =
                    reconciliation.reserveExpiredPaymentRefund(
                            verifiedPayment(), refundService);

            var gateway = mock(PaymentRefundGateway.class);

            when(gateway.createRefund(
                    eq(reserved.getId()), eq(INTENT_ID),
                    eq(AMOUNT), eq(CURRENCY)))
                    .thenThrow(new IllegalStateException(
                            "Simulated uncertain gateway response"));

            var execution = createExecutionService(
                    context, refundService, reconciliation, gateway);

            RefundOperation unresolved =
                    execution.executeReservedRefund(reserved.getId());

            assertEquals(
                    RefundOperation.RefundStatus.REQUIRES_RECONCILIATION,
                    unresolved.getStatus());

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);
            assertEquals(PaymentStatus.REFUND_PENDING, payment.getStatus());
            assertEquals(
                    reserved.getIdempotencyKey(),
                    payment.getRefundReservationToken());

            assertEquals(0, BigDecimal.ZERO.compareTo(
                    payment.getRefundedAmount()));

            RefundOperation retry =
                    execution.executeReservedRefund(reserved.getId());

            assertEquals(unresolved.getStatus(), retry.getStatus());

            verify(gateway, times(1)).createRefund(
                    eq(reserved.getId()), eq(INTENT_ID),
                    eq(AMOUNT), eq(CURRENCY));

            assertEquals(1L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(0L, context.template()
                    .count(new Query(), EarningsLedgerEntry.class));
        });
    }

    private RefundExecutionService createExecutionService(
            TestContext context,
            RefundTransactionService refundService,
            StripePaymentReconciliationTransactionService reconciliation,
            PaymentRefundGateway gateway) {

        var checkoutGateway = mock(PaymentCheckoutGateway.class);

        when(checkoutGateway.retrieveVerifiedPayment(
                eq(SESSION_ID), eq(PAYMENT_ID),
                eq(AMOUNT), eq(CURRENCY)))
                .thenReturn(java.util.Optional.of(verifiedPayment()));

        return createExecutionService(
                context, refundService, reconciliation,
                gateway, checkoutGateway);
    }

    /**
     * Builds refund execution with an explicitly supplied Checkout gateway.
     */
    private RefundExecutionService createExecutionService(
            TestContext context,
            RefundTransactionService refundService,
            StripePaymentReconciliationTransactionService reconciliation,
            PaymentRefundGateway gateway,
            PaymentCheckoutGateway checkoutGateway) {

        MongoTemplate template = context.template();
        MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

        var paymentRepository = factory.getRepository(PaymentRepository.class);
        var refundRepository = factory.getRepository(RefundOperationRepository.class);
        var ledgerRepository = factory.getRepository(EarningsLedgerRepository.class);
        var stateRepository = factory.getRepository(ProviderEarningsStateRepository.class);

        var ledgerTransaction = new EarningsLedgerTransactionService(
                ledgerRepository,
                stateRepository,
                template,
                context.transactionManager());

        var finalization = new RefundFinalizationService(
                paymentRepository,
                refundRepository,
                ledgerTransaction,
                template,
                context.transactionManager());


        return new RefundExecutionService(
                refundService,
                finalization,
                gateway,
                checkoutGateway,
                reconciliation,
                refundRepository,
                paymentRepository,
                template);
    }

    /**
     * Verifies unpaid Checkout expiration against the actual Stripe Sandbox.
     * External requests require explicit opt-in and test-mode credentials.
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "WP07_STRIPE_E2E", matches = "true")
    void expiresActualStripeCheckoutSession() {

        var properties = sandboxProperties();
        var gateway = new com.gamagerecruiters.marketplace.modules.payment.gateway
                .StripeCheckoutGateway(properties);

        withDatabase(context -> {
            Booking booking = seedBooking(
                    context, BookingStatus.EXPIRED,
                    Instant.now().minusSeconds(3600));

            String paymentId = "wp07-e2e-" + UUID.randomUUID();

            var session = gateway.createCheckoutSession(
                    paymentId,
                    AMOUNT,
                    CURRENCY,
                    "http://localhost:5173/payment/success",
                    "http://localhost:5173/payment/cancel");

            assertTrue(session.sessionId().startsWith("cs_test_"));

            seedPayment(context, booking.getId(), AMOUNT);

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);

            context.template().remove(payment);

            payment.setId(paymentId);
            payment.setGatewayRef(session.sessionId());

            context.template().insert(payment);

            var repository = new MongoRepositoryFactory(context.template())
                    .getRepository(PaymentRepository.class);

            var transactionService = reconciliationService(context);
            var refundService = createRefundService(context);

            var executionService = createExecutionService(
                    context,
                    refundService,
                    transactionService,
                    new com.gamagerecruiters.marketplace.modules.payment.gateway
                            .StripeRefundGateway(properties),
                    gateway);

            var reconciliation = new StripePaymentReconciliationService(
                    new PaymentPersistenceService(repository),
                    gateway,
                    transactionService,
                    refundService,
                    executionService,
                    true);

            assertEquals(
                    StripePaymentReconciliationService.ReconciliationResult
                            .CHECKOUT_EXPIRED,
                    reconciliation.expireCheckout(paymentId));

            Payment expired = repository.findById(paymentId).orElseThrow();

            assertEquals(PaymentStatus.FAILED, expired.getStatus());
            assertEquals(session.sessionId(), expired.getGatewayRef());
            assertNull(expired.getPaidAt());
            assertNull(expired.getGatewayPaymentIntentId());

            assertEquals(
                    StripePaymentReconciliationService.ReconciliationResult
                            .CHECKOUT_ALREADY_FINALIZED,
                    reconciliation.expireCheckout(paymentId));

            assertEquals(0L, context.template().count(
                    new Query(), RefundOperation.class));

            assertEquals(0L, context.template().count(
                    new Query(), EarningsLedgerEntry.class));

            System.out.println(
                    "WP07 STRIPE E2E: unpaid Checkout expiration verified");
        });
    }

    private com.gamagerecruiters.marketplace.modules.payment.config
            .StripeGatewayProperties sandboxProperties() {

        String key = System.getenv("STRIPE_SECRET_KEY");
        String webhookSecret = System.getenv("STRIPE_WEBHOOK_SECRET");

        assertNotNull(key, "Stripe test key required");
        assertTrue(key.startsWith("sk_test_"), "Test mode required");

        assertNotNull(webhookSecret, "Webhook secret required");
        assertTrue(webhookSecret.startsWith("whsec_"));

        return new com.gamagerecruiters.marketplace.modules.payment.config
                .StripeGatewayProperties(true, key, webhookSecret);
    }

    /**
     * Recovers an actual paid Stripe Checkout without relying on webhook delivery.
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "WP07_STRIPE_E2E", matches = "true")
    void reconcilesActualPaidStripeCheckout() {

        var properties = sandboxProperties();

        String paymentId = System.getenv("WP07_E2E_PAYMENT_ID");
        String sessionId = System.getenv("WP07_E2E_SESSION_ID");
        String intentId = System.getenv("WP07_E2E_INTENT_ID");

        assertNotNull(paymentId);
        assertTrue(paymentId.startsWith("wp07-paid-e2e-"));
        assertNotNull(sessionId);
        assertTrue(sessionId.startsWith("cs_test_"));
        assertNotNull(intentId);
        assertTrue(intentId.startsWith("pi_"));

        var gateway = new com.gamagerecruiters.marketplace.modules.payment.gateway
                .StripeCheckoutGateway(properties);

        withDatabase(context -> {
            Booking booking = seedBooking(
                    context, BookingStatus.AWAITING_PAYMENT,
                    Instant.now().plusSeconds(600));

            seedPayment(context, booking.getId(), AMOUNT);

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);

            context.template().remove(payment);

            payment.setId(paymentId);
            payment.setGatewayRef(sessionId);

            context.template().insert(payment);

            var repository = new MongoRepositoryFactory(context.template())
                    .getRepository(PaymentRepository.class);

            var transactionService = reconciliationService(context);
            var refundService = createRefundService(context);

            var executionService = createExecutionService(
                    context,
                    refundService,
                    transactionService,
                    new com.gamagerecruiters.marketplace.modules.payment.gateway
                            .StripeRefundGateway(properties),
                    gateway);

            var reconciliation = new StripePaymentReconciliationService(
                    new PaymentPersistenceService(repository),
                    gateway,
                    transactionService,
                    refundService,
                    executionService,
                    true);

            assertEquals(
                    StripePaymentReconciliationService.ReconciliationResult.CAPTURED,
                    reconciliation.reconcilePayment(paymentId));

            Payment captured = repository.findById(paymentId).orElseThrow();

            assertEquals(PaymentStatus.CAPTURED, captured.getStatus());
            assertEquals(intentId, captured.getGatewayPaymentIntentId());
            assertEquals(sessionId, captured.getGatewayRef());
            assertNotNull(captured.getPaidAt());
            assertNotNull(captured.getReceiptReference());

            assertEquals(
                    BookingStatus.CONFIRMED,
                    context.bookingRepository()
                            .findById(booking.getId()).orElseThrow().getStatus());

            assertEquals(
                    StripePaymentReconciliationService.ReconciliationResult
                            .ALREADY_CAPTURED,
                    reconciliation.reconcilePayment(paymentId));

            assertEquals(0L, context.template().count(
                    new Query(), RefundOperation.class));

            assertEquals(0L, context.template().count(
                    new Query(), EarningsLedgerEntry.class));

            System.out.println(
                    "WP07 STRIPE E2E: actual paid Checkout recovered");
            System.out.println(
                    "WP07 STRIPE E2E: booking confirmation verified");
            System.out.println(
                    "WP07 STRIPE E2E: repeated reconciliation verified");
        });
    }

    /**
     * Receives actual signed Stripe Sandbox webhook deliveries through
     * an isolated loopback HTTP receiver backed by a temporary database.
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "WP07_STRIPE_WEBHOOK_E2E", matches = "true")
    void receivesActualStripeWebhook() {

        var properties = sandboxProperties();

        String paymentId = System.getenv("WP07_WEBHOOK_PAYMENT_ID");
        String sessionId = System.getenv("WP07_WEBHOOK_SESSION_ID");

        assertNotNull(paymentId);
        assertTrue(paymentId.startsWith("wp07-webhook-e2e-"));
        assertNotNull(sessionId);
        assertTrue(sessionId.startsWith("cs_test_"));

        withDatabase(context -> {
            Booking booking = seedBooking(
                    context, BookingStatus.AWAITING_PAYMENT,
                    Instant.now().plusSeconds(1800));

            seedPayment(context, booking.getId(), AMOUNT);

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);

            context.template().remove(payment);
            payment.setId(paymentId);
            payment.setGatewayRef(sessionId);
            context.template().insert(payment);

            context.template().createCollection(StripeWebhookEvent.class);

            var factory = new MongoRepositoryFactory(context.template());

            var eventRepository = factory.getRepository(
                    StripeWebhookEventRepository.class);

            var paymentRepository = factory.getRepository(
                    PaymentRepository.class);

            var processingService = new StripeWebhookProcessingService(
                    new com.gamagerecruiters.marketplace.modules.payment.gateway
                            .StripeWebhookVerifier(properties),
                    new StripeWebhookEventRegistrationService(eventRepository),
                    new StripeWebhookTransactionService(
                            context.template(),
                            context.transactionManager(),
                            context.confirmationService(),
                            true));

            var completed = new java.util.concurrent.CountDownLatch(1);
            var processingLock = new Object();

            var verifiedEvent = new java.util.concurrent.atomic.AtomicReference<String>();

            com.sun.net.httpserver.HttpServer server;

            try {
                server = com.sun.net.httpserver.HttpServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 18707), 0);
            } catch (java.io.IOException exception) {
                throw new IllegalStateException(
                        "Unable to start isolated webhook receiver", exception);
            }

            server.createContext("/wp07-stripe-webhook", exchange -> {
                int status = 400;

                try {
                    if ("POST".equals(exchange.getRequestMethod())
                            && "/wp07-stripe-webhook".equals(
                                    exchange.getRequestURI().getPath())) {

                        byte[] body = exchange.getRequestBody()
                                .readNBytes(1048577);

                        if (body.length <= 1048576) {
                            String payload = new String(
                                    body, java.nio.charset.StandardCharsets.UTF_8);

                            String signature = exchange.getRequestHeaders()
                                    .getFirst("Stripe-Signature");

                            synchronized (processingLock) {
                                var verifier = new com.gamagerecruiters.marketplace
                                        .modules.payment.gateway
                                        .StripeWebhookVerifier(properties);

                                var event = verifier.verify(payload, signature);

                                var object = event.getDataObjectDeserializer()
                                        .getObject().orElse(null);

                                if (!Boolean.FALSE.equals(event.getLivemode())) {
                                    status = 400;
                                } else if (object instanceof
                                        com.stripe.model.checkout.Session session
                                        && sessionId.equals(session.getId())
                                        && paymentId.equals(
                                                session.getClientReferenceId())
                                        && "checkout.session.completed".equals(
                                                event.getType())) {

                                    processingService.process(payload, signature);

                                    // Reprocess the same authenticated delivery
                                    // to verify event idempotency.
                                    processingService.process(payload, signature);

                                    verifiedEvent.set(event.getId());
                                    status = 200;
                                } else {
                                    status = 200;
                                }
                            }
                        } else {
                            status = 413;
                        }
                    }
                } catch (Exception exception) {
                    System.err.println("Webhook processing failed: "
                            + exception.getClass().getSimpleName());
                    status = 400;
                }

                try {
                    exchange.sendResponseHeaders(status, -1);
                } finally {
                    exchange.close();
                }

                if (status == 200 && verifiedEvent.get() != null) {
                    completed.countDown();
                }
            });

            try {
                server.start();

                System.out.println(
                        "WP07 WEBHOOK RECEIVER READY: 127.0.0.1:18707");

                assertTrue(completed.await(
                        15, java.util.concurrent.TimeUnit.MINUTES),
                        "Actual Stripe webhook was not successfully processed");

                Payment captured = paymentRepository
                        .findById(paymentId).orElseThrow();

                assertEquals(PaymentStatus.CAPTURED, captured.getStatus());
                assertEquals(sessionId, captured.getGatewayRef());
                assertNotNull(captured.getGatewayPaymentIntentId());
                assertNotNull(captured.getPaidAt());

                assertEquals(BookingStatus.CONFIRMED,
                        context.bookingRepository()
                                .findById(booking.getId()).orElseThrow()
                                .getStatus());

                var event = eventRepository.findById(
                        verifiedEvent.get()).orElseThrow();

                assertEquals(StripeWebhookEvent.ProcessingStatus.PROCESSED,
                        event.getStatus());

                assertEquals(paymentId, event.getPaymentId());
                assertEquals(sessionId, event.getCheckoutSessionId());
                assertEquals(1L, eventRepository.count());

                System.out.println(
                        "WP07 STRIPE E2E: actual signed webhook verified");
                System.out.println(
                        "WP07 STRIPE E2E: booking confirmation verified");
                System.out.println(
                        "WP07 STRIPE E2E: duplicate processing verified");

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                        "Webhook test interrupted", exception);
            } finally {
                server.stop(0);
            }
        });
    }

    /**
     * Verifies automatic refund of an actual Sandbox payment
     * associated with an expired booking.
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "WP07_STRIPE_REFUND_E2E", matches = "true")
    void refundsActualLateStripePayment() {
        var properties = sandboxProperties();

        String paymentId = System.getenv("WP07_REFUND_PAYMENT_ID");
        String sessionId = System.getenv("WP07_REFUND_SESSION_ID");
        String intentId = System.getenv("WP07_REFUND_INTENT_ID");

        assertNotNull(paymentId);
        assertTrue(paymentId.startsWith("wp07-refund-e2e-"));
        assertNotNull(sessionId);
        assertTrue(sessionId.startsWith("cs_test_"));
        assertNotNull(intentId);
        assertTrue(intentId.startsWith("pi_"));

        var checkoutGateway =
                new com.gamagerecruiters.marketplace.modules.payment.gateway
                        .StripeCheckoutGateway(properties);

        var refundGateway =
                new com.gamagerecruiters.marketplace.modules.payment.gateway
                        .StripeRefundGateway(properties);

        withDatabase(context -> {
            Booking booking = seedBooking(
                    context, BookingStatus.EXPIRED,
                    Instant.now().minusSeconds(3600));

            seedPayment(context, booking.getId(), AMOUNT);

            Payment payment = context.template()
                    .findById(PAYMENT_ID, Payment.class);

            assertNotNull(payment);

            context.template().remove(payment);

            payment.setId(paymentId);
            payment.setGatewayRef(sessionId);

            context.template().insert(payment);

            var repository = new MongoRepositoryFactory(context.template())
                    .getRepository(PaymentRepository.class);

            var transactionService = reconciliationService(context);
            var refundService = createRefundService(context);

            var executionService = createExecutionService(
                    context,
                    refundService,
                    transactionService,
                    refundGateway,
                    checkoutGateway);

            var reconciliation = new StripePaymentReconciliationService(
                    new PaymentPersistenceService(repository),
                    checkoutGateway,
                    transactionService,
                    refundService,
                    executionService,
                    true);

            assertEquals(
                    StripePaymentReconciliationService.ReconciliationResult
                            .REFUND_SUCCEEDED,
                    reconciliation.reconcilePayment(paymentId));

            Payment refunded = repository.findById(paymentId).orElseThrow();

            assertEquals(PaymentStatus.REFUNDED, refunded.getStatus());
            assertEquals(intentId, refunded.getGatewayPaymentIntentId());
            assertEquals(sessionId, refunded.getGatewayRef());
            assertEquals(0, AMOUNT.compareTo(refunded.getRefundedAmount()));
            assertNotNull(refunded.getPaidAt());
            assertNull(refunded.getRefundReservationToken());
            assertNull(refunded.getRefundReservedAt());

            var operations = context.template()
                    .findAll(RefundOperation.class);

            assertEquals(1, operations.size());

            RefundOperation completed = operations.get(0);

            assertEquals(
                    RefundOperation.RefundStatus.SUCCEEDED,
                    completed.getStatus());

            assertNotNull(completed.getGatewayRefundReference());
            assertTrue(completed.getGatewayRefundReference().startsWith("re_"));

            RefundOperation retry =
                    executionService.executeReservedRefund(completed.getId());

            assertEquals(completed.getId(), retry.getId());
            assertEquals(completed.getStatus(), retry.getStatus());
            assertEquals(
                    completed.getGatewayRefundReference(),
                    retry.getGatewayRefundReference());

            assertEquals(1L, context.template()
                    .count(new Query(), RefundOperation.class));

            assertEquals(0L, context.template()
                    .count(new Query(), EarningsLedgerEntry.class));

            assertEquals(
                    BookingStatus.EXPIRED,
                    context.bookingRepository()
                            .findById(booking.getId())
                            .orElseThrow().getStatus());

            System.out.println(
                    "WP07 STRIPE E2E: actual late-payment refund succeeded");

            System.out.println(
                    "WP07 STRIPE E2E: full refund persisted");

            System.out.println(
                    "WP07 STRIPE E2E: expired booking preserved");

            System.out.println(
                    "WP07 STRIPE E2E: refund retry verified");
        });
    }

    private RefundTransactionService createRefundService(TestContext context) {
        MongoTemplate template = context.template();

        template.createCollection(RefundOperation.class);
        template.createCollection(EarningsLedgerEntry.class);
        template.createCollection(ProviderEarningsState.class);
        template.createCollection(DisputePayoutHold.class);

        template.getCollection("payment_refund_operations")
                .createIndex(
                        com.mongodb.client.model.Indexes.ascending("idempotencyKey"),
                        new com.mongodb.client.model.IndexOptions().unique(true));

        MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

        var paymentRepository = factory.getRepository(PaymentRepository.class);
        var refundRepository = factory.getRepository(RefundOperationRepository.class);
        var ledgerRepository = factory.getRepository(EarningsLedgerRepository.class);
        var stateRepository = factory.getRepository(ProviderEarningsStateRepository.class);
        var holdRepository = factory.getRepository(DisputePayoutHoldRepository.class);

        var ledgerTransaction = new EarningsLedgerTransactionService(
                ledgerRepository,
                stateRepository,
                template,
                context.transactionManager());

        var holdService = new DisputePayoutHoldTransactionService(
                holdRepository,
                ledgerRepository,
                new EarningsBalanceCalculator(),
                ledgerTransaction,
                context.transactionManager());

        var bookingFacade = new BookingFacadeImpl(
                context.bookingRepository(),
                new BookingPaymentPolicy(15, 15));

        return new RefundTransactionService(
                paymentRepository,
                refundRepository,
                bookingFacade,
                new RefundCommissionCalculator(),
                new RefundReservationService(template),
                new RefundEarningsAllocationService(
                        ledgerRepository,
                        new EarningsBalanceCalculator()),
                ledgerTransaction,
                holdRepository,
                holdService,
                template,
                context.transactionManager());
    }

    private StripePaymentReconciliationTransactionService reconciliationService(
            TestContext context) {

        return new StripePaymentReconciliationTransactionService(
                context.template(),
                context.transactionManager(),
                context.confirmationService(),
                true);
    }

    private com.gamagerecruiters.marketplace.modules.payment.gateway
            .PaymentCheckoutGateway.VerifiedCheckoutPayment verifiedPayment() {

        return verifiedPayment("CARD");
    }

    private com.gamagerecruiters.marketplace.modules.payment.gateway
            .PaymentCheckoutGateway.VerifiedCheckoutPayment verifiedPayment(
                    String paymentMethod) {

        return new com.gamagerecruiters.marketplace.modules.payment.gateway
                .PaymentCheckoutGateway.VerifiedCheckoutPayment(
                        SESSION_ID,
                        PAYMENT_ID,
                        INTENT_ID,
                        AMOUNT,
                        CURRENCY,
                        paymentMethod);
    }

    private void withDatabase(Consumer<TestContext> action) {
        String databaseName = "wp07_reconciliation_test_"
                + UUID.randomUUID()
                        .toString().replace("-", "");

        SecurityContextHolder.clearContext();

        try (MongoClient client = MongoClients.create(mongoUri)) {

            try {
                MongoTemplate template = new MongoTemplate(client, databaseName);

                template.createCollection(Booking.class);
                template.createCollection(Payment.class);

                MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

                BookingRepository bookingRepository = factory.getRepository(
                        BookingRepository.class);

                MongoTransactionManager transactionManager = new MongoTransactionManager(
                        template.getMongoDatabaseFactory());

                BookingFacadeImpl bookingFacade = new BookingFacadeImpl(
                        bookingRepository,
                        new BookingPaymentPolicy(15, 15));

                BookingPaymentConfirmationService confirmationService = new BookingPaymentConfirmationService(
                        bookingFacade);

                action.accept(new TestContext(
                        template,
                        bookingRepository,
                        transactionManager,
                        confirmationService));

            } finally {
                // Drop only the uniquely named test database.
                client.getDatabase(databaseName).drop();

                SecurityContextHolder.clearContext();
            }
        }
    }

    /**
     * Creates a terminal unpaid booking using the WP05 status transition model.
     */
    private Booking seedTerminalUnpaidBooking(
            TestContext context,
            BookingStatus terminalStatus,
            Instant paymentDueAt) {

        if (terminalStatus == BookingStatus.EXPIRED) {
            return seedBooking(context, terminalStatus, paymentDueAt);
        }

        Booking booking = seedBooking(
                context,
                BookingStatus.AWAITING_PAYMENT,
                paymentDueAt);

        String actor = switch (terminalStatus) {
            case CANCELLED_BY_CUSTOMER -> CUSTOMER_ID;
            case CANCELLED_BY_PROVIDER -> PROVIDER_ID;
            default -> throw new IllegalArgumentException(
                    "Unsupported cancellation status");
        };

        booking.changeStatus(
                terminalStatus,
                actor,
                "Integration test pre-payment cancellation",
                booking.getAcceptedAt().plusSeconds(60));

        return context.bookingRepository().save(booking);
    }

    private Booking seedBooking(
            TestContext context,
            BookingStatus status,
            Instant paymentDueAt) {

        Booking booking = new Booking();

        Instant acceptedAt = paymentDueAt.minusSeconds(900);

        Instant slotStart = NOW.plus(Duration.ofDays(2));

        booking.setRef("BK-IT-" + UUID.randomUUID());
        booking.setCustomerId(CUSTOMER_ID);
        booking.setProviderId(PROVIDER_ID);
        booking.setListingId("listing-001");

        booking.setSlotStart(slotStart);
        booking.setSlotEnd(
                slotStart.plus(Duration.ofHours(1)));

        booking.setDurationMinutes(60);
        booking.setStatus(status);
        booking.setCreatedAt(acceptedAt.minusSeconds(60));
        booking.setUpdatedAt(acceptedAt);
        booking.setAcceptedAt(acceptedAt);
        booking.setPaymentDueAt(paymentDueAt);

        booking.setPriceSnapshot(
                new BookingPriceSnapshot(
                        "Home Cleaning",
                        "category-001",
                        "FIXED",
                        AMOUNT,
                        List.of(),
                        AMOUNT,
                        CURRENCY,
                        COMMISSION_RATE,
                        60,
                        acceptedAt.minusSeconds(60)));

        return context.template().insert(booking);
    }

    private void seedPayment(
            TestContext context,
            String bookingId,
            BigDecimal amount) {

        Payment payment = new Payment();

        payment.setId(PAYMENT_ID);
        payment.setBookingId(bookingId);
        payment.setCustomerId(CUSTOMER_ID);

        payment.setAmount(amount);
        payment.setCurrency(CURRENCY);
        payment.setCommissionRate(COMMISSION_RATE);

        payment.setCommissionAmount(
                amount.multiply(COMMISSION_RATE)
                        .setScale(
                                2,
                                java.math.RoundingMode.HALF_UP));

        payment.setRefundedAmount(
                new BigDecimal("0.00"));

        payment.setStatus(PaymentStatus.INITIATED);
        payment.setGatewayRef(SESSION_ID);

        payment.setCreatedAt(NOW.minusSeconds(60));
        payment.setUpdatedAt(NOW.minusSeconds(60));

        context.template().insert(payment);
    }

    private record TestContext(
            MongoTemplate template,
            BookingRepository bookingRepository,
            MongoTransactionManager transactionManager,
            BookingPaymentConfirmationService confirmationService) {
    }
}
