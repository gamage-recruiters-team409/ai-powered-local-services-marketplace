package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.transaction.support.TransactionTemplate;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPLICA_TESTS",
        matches = "true")
class RecurringSeriesCaptureMongoIntegrationTest {

    private static final String PREFIX =
            "wp07_series_capture_";

    private static final String SESSION_ID =
            "cs_test_series_capture";

    private static final String INTENT_ID =
            "pi_seriescapture";

    private MongoClient client;
    private String databaseName;
    private MongoTemplate mongoTemplate;
    private TransactionTemplate transactions;

    private BookingPaymentConfirmationService confirmation;

    private RecurringSeriesCaptureService captureService;

    private RecurringSeriesPayment series;

    @BeforeEach
    void setUp() {

        databaseName = PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        String mongoUri = System.getProperty(
                "wp07.test.mongo.uri",
                "mongodb://127.0.0.1:27018/?replicaSet=wp07test");

        MongoClientSettings mongoSettings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(mongoUri))
                .applyToClusterSettings(cluster ->
                        cluster.serverSelectionTimeout(5, TimeUnit.SECONDS))
                .build();

        client = MongoClients.create(mongoSettings);

        var factory = new SimpleMongoClientDatabaseFactory(
                client, databaseName);

        mongoTemplate = new MongoTemplate(factory);

        mongoTemplate.createCollection(Payment.class);
        mongoTemplate.createCollection(RecurringSeriesPayment.class);

        var manager = new MongoTransactionManager(factory);

        transactions = new TransactionTemplate(manager);

        confirmation = mock(
                BookingPaymentConfirmationService.class);

        captureService = new RecurringSeriesCaptureService(
                mongoTemplate, confirmation, true);

        var plans = mock(RecurringPaymentPlanService.class);

        Instant accepted = Instant.now().minusSeconds(60);
        Instant due = accepted.plusSeconds(86400);

        var plan = new RecurringPaymentPlan(
                "series-1",
                "customer-1",
                "LKR",
                due,
                List.of(
                        allocation("booking-1", accepted, due),
                        allocation("booking-2", accepted, due),
                        allocation("booking-3", accepted, due)));

        when(plans.buildPlan("series-1", "customer-1"))
                .thenReturn(plan);

        var persistence =
                new RecurringSeriesPaymentPersistenceService(
                        mongoTemplate, manager, plans);

        series = persistence.createInitialPayment(
                "series-1", "customer-1");

        var reservations =
                new RecurringSeriesCheckoutReservationService(
                        mongoTemplate);

        String token = reservations.tryReserve(series.id());

        assertNotNull(token);

        assertTrue(reservations.markSubmissionStarted(
                series.id(), token));

        assertTrue(reservations.attachSession(
                series.id(), token, SESSION_ID));

        series = reservations.findById(series.id());

        assertNotNull(series);
    }

    @AfterEach
    void cleanUp() {

        if (client != null) {
            try {
                if (databaseName != null
                        && databaseName.startsWith(PREFIX)) {

                    client.getDatabase(databaseName).drop();
                }
            } finally {
                client.close();
            }
        }
    }

    @Test
    void capturesSeriesAndAllVisitPayments() {

        assertTrue(capture(verified()));

        RecurringSeriesPayment stored = storedSeries();

        assertEquals(
                RecurringSeriesPayment.Status.CAPTURED,
                stored.status());

        assertEquals(SESSION_ID, stored.gatewayRef());
        assertEquals(INTENT_ID, stored.gatewayPaymentIntentId());

        assertNotNull(stored.paidAt());

        assertEquals(
                new BigDecimal("15000.00"),
                stored.totalAmount());

        List<Payment> visits =
                mongoTemplate.findAll(Payment.class);

        assertEquals(3, visits.size());

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal commission = BigDecimal.ZERO;

        for (Payment visit : visits) {

            assertEquals(
                    PaymentStatus.CAPTURED,
                    visit.getStatus());

            assertEquals(
                    series.id(),
                    visit.getRecurringSeriesPaymentId());

            assertEquals(stored.paidAt(), visit.getPaidAt());
            assertEquals("CARD", visit.getPaymentMethod());

            assertNull(visit.getGatewayRef());
            assertNull(visit.getGatewayPaymentIntentId());

            assertEquals(
                    "RCT-" + visit.getId(),
                    visit.getReceiptReference());

            assertEquals(
                    new BigDecimal("0.00"),
                    visit.getRefundedAmount());

            total = total.add(visit.getAmount());

            commission = commission.add(
                    visit.getCommissionAmount());

            verify(confirmation).confirmVerifiedPayment(
                    argThat(payment ->
                            payment != null
                            && visit.getId().equals(payment.getId())
                            && payment.getStatus()
                                    == PaymentStatus.CAPTURED));
        }

        assertEquals(new BigDecimal("15000.00"), total);

        assertEquals(new BigDecimal("1500.00"), commission);

        verify(confirmation, times(3))
                .confirmVerifiedPayment(any(Payment.class));
    }

    @Test
    void nullPaymentMethodPreservesExistingVisitMethods() {
        for (Payment visit : mongoTemplate.findAll(Payment.class)) {
            visit.setPaymentMethod("CARD");
            mongoTemplate.save(visit);
        }

        assertTrue(capture(verifiedWithPaymentMethod(null)));

        List<Payment> capturedVisits = mongoTemplate.findAll(Payment.class);
        assertEquals(3, capturedVisits.size());
        for (Payment visit : capturedVisits) {
            assertEquals("CARD", visit.getPaymentMethod());
        }
    }

    @Test
    void reconciliationCapturesSeriesAndIsIdempotent() {
        var manager = new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        var reconciliation = new StripePaymentReconciliationTransactionService(
                mongoTemplate, manager, confirmation, true);
        assertTrue(reconciliation.finalizeVerifiedPayment(verified()));
        assertFalse(reconciliation.finalizeVerifiedPayment(verified()));
        assertEquals(RecurringSeriesPayment.Status.CAPTURED, storedSeries().status());
        verify(confirmation, times(3)).confirmVerifiedPayment(any(Payment.class));
    }

    @Test
    void duplicateCaptureDoesNotConfirmBookingsAgain() {

        assertTrue(capture(verified()));

        RecurringSeriesPayment original = storedSeries();

        assertFalse(capture(verified()));

        assertEquals(original, storedSeries());

        verify(confirmation, times(3))
                .confirmVerifiedPayment(any(Payment.class));
    }

    @Test
    void rejectsIncorrectTotalAmount() {

        assertThrows(IllegalStateException.class,
                () -> capture(evidence(
                        SESSION_ID,
                        INTENT_ID,
                        "14999.99",
                        "LKR")));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsDifferentIntentAfterCapture() {

        assertTrue(capture(verified()));

        RecurringSeriesPayment original = storedSeries();

        assertThrows(IllegalStateException.class,
                () -> capture(evidence(
                        SESSION_ID,
                        "pi_different",
                        "15000.00",
                        "LKR")));

        assertEquals(original, storedSeries());

        verify(confirmation, times(3))
                .confirmVerifiedPayment(any(Payment.class));
    }

    @Test
    void rejectsMissingVisitPayment() {

        mongoTemplate.remove(
                visitQuery("booking-3"), Payment.class);

        assertThrows(IllegalStateException.class,
                () -> capture(verified()));

        assertUncaptured(2);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsModifiedFinancialAllocation() {

        mongoTemplate.updateFirst(
                visitQuery("booking-2"),
                new Update().set(
                        "amount", new BigDecimal("6000.00")),
                Payment.class);

        assertThrows(IllegalStateException.class,
                () -> capture(verified()));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rollsBackCaptureWhenLaterBookingConfirmationFails() {

        doAnswer(invocation -> {

            Payment visit = invocation.getArgument(0);

            assertEquals(
                    PaymentStatus.CAPTURED,
                    visit.getStatus());

            if ("booking-3".equals(visit.getBookingId())) {

                throw new IllegalStateException(
                        "Simulated booking confirmation failure");
            }

            return null;

        }).when(confirmation)
                .confirmVerifiedPayment(any(Payment.class));

        assertThrows(IllegalStateException.class,
                () -> capture(verified()));

        assertUncaptured(3);

        verify(confirmation, times(3))
                .confirmVerifiedPayment(any(Payment.class));
    }

    @Test
    void rejectsIntentOwnedByIndividualPayment() {

        Payment individual = new Payment();

        individual.setId("individual-payment");
        individual.setBookingId("individual-booking");
        individual.setCustomerId("customer-2");
        individual.setCurrency("LKR");
        individual.setAmount(new BigDecimal("5000.00"));
        individual.setCommissionRate(new BigDecimal("0.10"));
        individual.setCommissionAmount(new BigDecimal("500.00"));
        individual.setRefundedAmount(new BigDecimal("0.00"));
        individual.setStatus(PaymentStatus.CAPTURED);
        individual.setGatewayRef("cs_test_individual");
        individual.setGatewayPaymentIntentId(INTENT_ID);
        individual.setCreatedAt(Instant.now());
        individual.setUpdatedAt(Instant.now());
        individual.setPaidAt(Instant.now());

        mongoTemplate.insert(individual);

        assertThrows(IllegalStateException.class,
                () -> capture(verified()));

        assertUncaptured(3);

        assertEquals(
                INTENT_ID,
                mongoTemplate.findById(
                        individual.getId(),
                        Payment.class)
                        .getGatewayPaymentIntentId());

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsCaptureOutsideMongoTransaction() {

        assertThrows(IllegalStateException.class,
                () -> captureService.captureWithinTransaction(
                        verified()));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsCaptureWhenBookingConfirmationDisabled() {

        var disabled = new RecurringSeriesCaptureService(
                mongoTemplate, confirmation, false);

        assertThrows(IllegalStateException.class,
                () -> transactions.execute(status ->
                        disabled.captureWithinTransaction(
                                verified())));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsMismatchedCheckoutSession() {

        assertThrows(IllegalStateException.class,
                () -> capture(evidence(
                        "cs_test_other",
                        INTENT_ID,
                        "15000.00",
                        "LKR")));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void rejectsUnsupportedCurrency() {

        assertThrows(IllegalArgumentException.class,
                () -> capture(evidence(
                        SESSION_ID,
                        INTENT_ID,
                        "15000.00",
                        "USD")));

        assertUncaptured(3);

        verifyNoInteractions(confirmation);
    }

    @Test
    void recognizesCapturedRecurringVisitExactlyOnce() {
        assertTrue(capture(verified()));
        Payment visit = mongoTemplate.findOne(visitQuery("booking-1"), Payment.class);
        var recognition = recurringRecognitionService();
        var pending = recurringPendingEvent(visit);
        var first = recognition.recognizeAtomically(visit, pending);
        var retry = recognition.recognizeAtomically(visit, pending);
        assertEquals(first.getId(), retry.getId());
        assertEquals(1L, mongoTemplate.getCollection("earnings_ledger").countDocuments());
        var state = mongoTemplate.findById(
                new com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState("provider-1", "LKR").getId(),
                com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState.class);
        assertNotNull(state);
        assertEquals(0, new BigDecimal("4500.00").compareTo(state.getPending()));
    }

    @Test
    void missingRecurringParentRejectsRecognitionWithoutFinancialWrites() {
        assertTrue(capture(verified()));
        Payment visit = mongoTemplate.findOne(visitQuery("booking-1"), Payment.class);
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(series.id())), RecurringSeriesPayment.class);
        var recognition = recurringRecognitionService();
        assertThrows(IllegalStateException.class,
                () -> recognition.recognizeAtomically(visit, recurringPendingEvent(visit)));
        assertEquals(0L, mongoTemplate.getCollection("earnings_ledger").countDocuments());
        assertEquals(0L, mongoTemplate.getCollection("provider_earnings_state").countDocuments());
    }

    @Test
    void releasesCapturedRecurringVisitExactlyOnce() {
        assertTrue(capture(verified()));
        Payment visit = mongoTemplate.findOne(visitQuery("booking-1"), Payment.class);
        Instant paidAt = Instant.now().minusSeconds(120L * 3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        // Keep parent and all child capture timestamps consistent.
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(series.id())),
                new Update().set("paidAt", paidAt).set("createdAt", paidAt.minusSeconds(60)), RecurringSeriesPayment.class);
        mongoTemplate.updateMulti(Query.query(Criteria.where("recurringSeriesPaymentId").is(series.id())),
                new Update().set("paidAt", paidAt), Payment.class);
        visit = mongoTemplate.findOne(visitQuery("booking-1"), Payment.class);
        var recognition = recurringRecognitionService();
        recognition.recognizeAtomically(visit, recurringPendingEvent(visit));
        var release = recurringReleaseService(visit);
        assertEquals(EarningsReleaseTransactionService.ReleaseResult.RELEASED,
                release.releaseMaturedEarnings(visit.getId()));
        assertEquals(EarningsReleaseTransactionService.ReleaseResult.ALREADY_RELEASED,
                release.releaseMaturedEarnings(visit.getId()));
        assertEquals(2L, mongoTemplate.getCollection("earnings_ledger").countDocuments());
        var state = mongoTemplate.findById(
                new com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState("provider-1", "LKR").getId(),
                com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState.class);
        assertNotNull(state);
        assertEquals(0, BigDecimal.ZERO.compareTo(state.getPending()));
        assertEquals(0, new BigDecimal("4500.00").compareTo(state.getAvailable()));
    }

    private EarningsReleaseTransactionService recurringReleaseService(Payment visit) {
        var factory = new org.springframework.data.mongodb.repository.support.MongoRepositoryFactory(mongoTemplate);
        var ledger = factory.getRepository(com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository.class);
        var states = factory.getRepository(com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository.class);
        var persistence = mock(PaymentPersistenceService.class);
        when(persistence.findPaymentById(visit.getId())).thenAnswer(invocation ->
                java.util.Optional.ofNullable(mongoTemplate.findById(visit.getId(), Payment.class)));
        var bookings = mock(com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade.class);
        when(bookings.getBookingParticipants(visit.getBookingId())).thenReturn(
                new com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants(
                        visit.getBookingId(), null, "listing-1", "customer-1", "provider-1",
                        com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus.COMPLETED, null, null));
        var completion = mock(com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup.class);
        when(completion.findConfirmedAt(visit.getBookingId())).thenReturn(
                java.util.Optional.of(Instant.now().minusSeconds(80L * 3600)));
        var holds = mock(com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository.class);
        when(holds.findByBookingId(visit.getBookingId())).thenReturn(List.of());
        var manager = new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        return new EarningsReleaseTransactionService(persistence, bookings, completion, holds,
                ledger, new EarningsBalanceCalculator(),
                new EarningsLedgerTransactionService(ledger, states, mongoTemplate, manager),
                mongoTemplate, manager, mock(BookingCancellationEligibilityService.class));
    }

    private EarningsRecognitionTransactionService recurringRecognitionService() {
        mongoTemplate.createCollection("earnings_ledger");
        mongoTemplate.createCollection("provider_earnings_state");
        new com.gamagerecruiters.marketplace.modules.payment.initializer.EarningsLedgerIndexInitializer(mongoTemplate).initializeIndexes();
        var factory = new org.springframework.data.mongodb.repository.support.MongoRepositoryFactory(mongoTemplate);
        var ledger = factory.getRepository(com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository.class);
        var states = factory.getRepository(com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository.class);
        var manager = new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        var ledgerTransaction = new EarningsLedgerTransactionService(ledger, states, mongoTemplate, manager);
        return new EarningsRecognitionTransactionService(mongoTemplate,
                new EarningsLedgerService(ledger, ledgerTransaction), ledgerTransaction, manager);
    }

    private com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry recurringPendingEvent(Payment visit) {
        var entry = new com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry();
        entry.setEventKey("earning-pending:" + visit.getId());
        entry.setPaymentId(visit.getId());
        entry.setBookingId(visit.getBookingId());
        entry.setProviderId("provider-1");
        entry.setCurrency("LKR");
        entry.setAmount(new BigDecimal("4500.00"));
        entry.setEventType(com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType.EARNING_PENDING);
        entry.setCreatedAt(Instant.now());
        return entry;
    }

    @Test
    void expiresRecurringVisitsAtomically() {
        var service = recurringExpiryService();
        var expected = service.requireRecurringExpiryEligibility(series.id());
        service.finalizeRecurringExpiredCheckout(expected, recurringExpiredSession());
        assertEquals(RecurringSeriesPayment.Status.FAILED,
                mongoTemplate.findById(series.id(), RecurringSeriesPayment.class).status());
        assertEquals(3L, mongoTemplate.count(Query.query(Criteria.where("recurringSeriesPaymentId")
                .is(series.id()).and("status").is(PaymentStatus.FAILED)), Payment.class));
    }

    @Test
    void rejectsChangedRecurringAllocationDuringExpiry() {
        var service = recurringExpiryService();
        var expected = service.requireRecurringExpiryEligibility(series.id());
        mongoTemplate.updateFirst(visitQuery("booking-2"),
                new org.springframework.data.mongodb.core.query.Update().set("amount", new BigDecimal("1.00")), Payment.class);
        assertThrows(IllegalStateException.class,
                () -> service.finalizeRecurringExpiredCheckout(expected, recurringExpiredSession()));
        assertRecurringStillInitiated();
    }

    @Test
    void rejectsPaidRecurringSessionDuringExpiry() {
        var service = recurringExpiryService();
        var expected = service.requireRecurringExpiryEligibility(series.id());
        var paid = new com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession(
                SESSION_ID, null, "complete", "paid");
        assertThrows(IllegalStateException.class,
                () -> service.finalizeRecurringExpiredCheckout(expected, paid));
        assertRecurringStillInitiated();
    }

    @Test
    void recurringExpiryRetryReturnsFailedParent() {
        var service = recurringExpiryService();
        var expected = service.requireRecurringExpiryEligibility(series.id());
        service.finalizeRecurringExpiredCheckout(expected, recurringExpiredSession());
        assertEquals(RecurringSeriesPayment.Status.FAILED,
                service.requireRecurringExpiryEligibility(series.id()).status());
        assertThrows(IllegalStateException.class,
                () -> service.finalizeRecurringExpiredCheckout(expected, recurringExpiredSession()));
        assertEquals(3L, mongoTemplate.count(Query.query(Criteria.where("recurringSeriesPaymentId")
                .is(series.id()).and("status").is(PaymentStatus.FAILED)), Payment.class));
    }

    @Test
    void expiresMixedRecurringCheckoutAtomically() {
        var service = recurringExpiryService();

        when(confirmation.isTerminalUnpaidBooking(any(Payment.class)))
                .thenAnswer(invocation -> {
                    Payment visit = invocation.getArgument(0);
                    return "booking-3".equals(visit.getBookingId());
                });

        var expected =
                service.requireRecurringExpiryEligibility(series.id());

        service.finalizeRecurringExpiredCheckout(
                expected, recurringExpiredSession());

        var finalized = mongoTemplate.findById(
                series.id(), RecurringSeriesPayment.class);

        assertEquals(RecurringSeriesPayment.Status.FAILED,
                finalized.status());

        assertTrue(finalized.checkoutExpiryVerifiedAt() != null);
        assertEquals(series.plan(), finalized.plan());

        assertEquals(3L, mongoTemplate.count(
                Query.query(Criteria.where("recurringSeriesPaymentId")
                        .is(series.id())
                        .and("status").is(PaymentStatus.FAILED)),
                Payment.class));

        assertEquals(RecurringSeriesPayment.Status.FAILED,
                service.requireRecurringExpiryEligibility(
                        series.id()).status());
    }

    @Test
    void replacementCheckoutRequiresVerifiedExpiryAndPreservesAllocations() {

        var plans = mock(RecurringPaymentPlanService.class);

        var remainingPlan = new RecurringPaymentPlan(
                series.plan().seriesId(),
                series.plan().customerId(),
                series.plan().currency(),
                series.plan().paymentDueAt(),
                series.plan().allocations().subList(0, 2));

        when(plans.buildPlan("series-1", "customer-1"))
                .thenReturn(remainingPlan);

        var persistence = new RecurringSeriesPaymentPersistenceService(
                mongoTemplate,
                new MongoTransactionManager(
                        mongoTemplate.getMongoDatabaseFactory()),
                plans);

        assertThrows(IllegalStateException.class,
                () -> persistence.createReplacementPayment(
                        series.id(), "series-1", "customer-1"));

        var expiry = recurringExpiryService();

        when(confirmation.isTerminalUnpaidBooking(any(Payment.class)))
                .thenAnswer(invocation -> {
                    Payment visit = invocation.getArgument(0);
                    return "booking-3".equals(visit.getBookingId());
                });

        var expected =
                expiry.requireRecurringExpiryEligibility(series.id());

        expiry.finalizeRecurringExpiredCheckout(
                expected, recurringExpiredSession());

        var replacement = persistence.createReplacementPayment(
                series.id(), "series-1", "customer-1");

        assertEquals(series.id(), replacement.previousPaymentId());
        assertEquals(remainingPlan, replacement.plan());

        assertEquals(RecurringSeriesPayment.Status.INITIATED,
                replacement.status());

        assertNull(replacement.gatewayRef());
        assertNull(replacement.gatewayPaymentIntentId());

        assertEquals(new BigDecimal("10000.00"),
                replacement.totalAmount());

        var repeated = persistence.createReplacementPayment(
                series.id(), "series-1", "customer-1");

        assertEquals(replacement.id(), repeated.id());

        assertEquals(2L, mongoTemplate.count(
                new Query(), RecurringSeriesPayment.class));

        assertEquals(5L, mongoTemplate.count(
                new Query(), Payment.class));

        var original = mongoTemplate.findById(
                series.id(), RecurringSeriesPayment.class);

        assertEquals(series.plan(), original.plan());

        assertEquals(RecurringSeriesPayment.Status.FAILED,
                original.status());

        assertNotNull(original.checkoutExpiryVerifiedAt());

        for (var allocation : remainingPlan.allocations()) {

            var visit = mongoTemplate.findById(
                    BookingPaymentIdentity.recurringVisitPaymentId(
                            allocation.bookingId(),
                            remainingPlan.seriesId(),
                            replacement.id()),
                    Payment.class);

            assertNotNull(visit);
            assertEquals(PaymentStatus.INITIATED, visit.getStatus());
            assertEquals(replacement.id(),
                    visit.getRecurringSeriesPaymentId());
            assertEquals(allocation.amount(), visit.getAmount());
            assertEquals(allocation.commissionAmount(),
                    visit.getCommissionAmount());
        }

        var reservations =
                new RecurringSeriesCheckoutReservationService(
                        mongoTemplate);

        String token = reservations.tryReserve(replacement.id());

        assertNotNull(token);
        assertTrue(reservations.markSubmissionStarted(
                replacement.id(), token));

        assertTrue(reservations.attachSession(
                replacement.id(), token, "cs_test_replacement"));

        assertEquals("cs_test_replacement",
                reservations.findById(replacement.id()).gatewayRef());
    }

    private StripePaymentReconciliationTransactionService recurringExpiryService() {
        when(confirmation.isTerminalUnpaidBooking(any(Payment.class)))
                .thenReturn(true);
        return new StripePaymentReconciliationTransactionService(mongoTemplate,
                new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory()), confirmation, true);
    }

    private com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession recurringExpiredSession() {
        return new com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.RecoveredCheckoutSession(
                SESSION_ID, null, "expired", "unpaid");
    }

    private void assertRecurringStillInitiated() {
        assertEquals(RecurringSeriesPayment.Status.INITIATED,
                mongoTemplate.findById(series.id(), RecurringSeriesPayment.class).status());
        assertEquals(3L, mongoTemplate.count(Query.query(Criteria.where("recurringSeriesPaymentId")
                .is(series.id()).and("status").is(PaymentStatus.INITIATED)), Payment.class));
    }

    @Test
    void mixedCaptureConfirmsPayableVisitsAndReservesOnlyTerminalRefund() {
        var refunds = mock(RefundTransactionService.class);

        String terminalId =
                BookingPaymentIdentity.initialPaymentId("booking-3");

        when(confirmation.isTerminalUnpaidBooking(any(Payment.class)))
                .thenAnswer(invocation -> {
                    Payment visit = invocation.getArgument(0);
                    return "booking-3".equals(visit.getBookingId());
                });

        when(refunds.reserveRefund(
                eq(terminalId),
                eq("expired-payment-refund:" + terminalId),
                eq(new BigDecimal("5000.00"))))
                .thenAnswer(invocation -> {
                    assertTrue(org.springframework.transaction.support
                            .TransactionSynchronizationManager
                            .isActualTransactionActive());

                    assertEquals(
                            RecurringSeriesPayment.Status.CAPTURED,
                            storedSeries().status());

                    Payment visit = mongoTemplate.findById(
                            terminalId, Payment.class);

                    assertNotNull(visit);
                    assertEquals(PaymentStatus.CAPTURED, visit.getStatus());
                    return null;
                });

        assertTrue(Boolean.TRUE.equals(transactions.execute(status ->
                captureService.captureWithinTransaction(
                        verified(), false, refunds))));

        var captured = storedSeries();

        assertEquals(RecurringSeriesPayment.Status.CAPTURED,
                captured.status());
        assertEquals(series.plan(), captured.plan());
        assertEquals(new BigDecimal("15000.00"), captured.totalAmount());

        assertFalse(Boolean.TRUE.equals(transactions.execute(status ->
                captureService.captureWithinTransaction(
                        verified(), false, refunds))));

        assertEquals(captured, storedSeries());

        verify(confirmation, times(2))
                .confirmVerifiedPayment(any(Payment.class));

        verify(confirmation, never()).confirmVerifiedPayment(
                argThat(payment -> payment != null
                        && terminalId.equals(payment.getId())));

        verify(refunds, times(1)).reserveRefund(
                terminalId,
                "expired-payment-refund:" + terminalId,
                new BigDecimal("5000.00"));

        verifyNoMoreInteractions(refunds);
    }

    @Test
    void mixedCaptureRollsBackWhenRefundReservationFails() {
        var refunds = mock(RefundTransactionService.class);

        when(confirmation.isTerminalUnpaidBooking(any(Payment.class)))
                .thenAnswer(invocation -> {
                    Payment visit = invocation.getArgument(0);
                    return "booking-3".equals(visit.getBookingId());
                });

        String terminalId =
                BookingPaymentIdentity.initialPaymentId("booking-3");

        when(refunds.reserveRefund(
                eq(terminalId),
                eq("expired-payment-refund:" + terminalId),
                eq(new BigDecimal("5000.00"))))
                .thenThrow(new IllegalStateException(
                        "Simulated refund reservation failure"));

        assertThrows(IllegalStateException.class,
                () -> transactions.execute(status ->
                        captureService.captureWithinTransaction(
                                verified(), false, refunds)));

        assertUncaptured(3);

        verify(refunds, times(1)).reserveRefund(
                terminalId,
                "expired-payment-refund:" + terminalId,
                new BigDecimal("5000.00"));
    }

    private boolean capture(VerifiedCheckoutPayment verified) {

        return Boolean.TRUE.equals(
                transactions.execute(status ->
                        captureService.captureWithinTransaction(
                                verified)));
    }

    private VerifiedCheckoutPayment verified() {

        return evidence(
                SESSION_ID,
                INTENT_ID,
                "15000.00",
                "LKR");
    }

    private VerifiedCheckoutPayment verifiedWithPaymentMethod(
            String paymentMethod) {

        return new VerifiedCheckoutPayment(
                SESSION_ID,
                series.id(),
                INTENT_ID,
                new BigDecimal("15000.00"),
                "LKR",
                paymentMethod);
    }

    private VerifiedCheckoutPayment evidence(
            String sessionId,
            String intentId,
            String amount,
            String currency) {

        return new VerifiedCheckoutPayment(
                sessionId,
                series.id(),
                intentId,
                new BigDecimal(amount),
                currency,
                "CARD");
    }

    private RecurringSeriesPayment storedSeries() {

        RecurringSeriesPayment stored = mongoTemplate.findById(
                series.id(), RecurringSeriesPayment.class);

        assertNotNull(stored);

        return stored;
    }

    private Query visitQuery(String bookingId) {

        return Query.query(Criteria.where("_id").is(
                BookingPaymentIdentity.initialPaymentId(
                        bookingId)));
    }

    private void assertUncaptured(int expectedVisits) {

        RecurringSeriesPayment stored = storedSeries();

        assertEquals(
                RecurringSeriesPayment.Status.INITIATED,
                stored.status());

        assertEquals(SESSION_ID, stored.gatewayRef());

        assertNull(stored.gatewayPaymentIntentId());
        assertNull(stored.paidAt());

        List<Payment> visits = mongoTemplate.find(
                Query.query(
                        Criteria.where("recurringSeriesPaymentId")
                                .is(series.id())),
                Payment.class);

        assertEquals(expectedVisits, visits.size());

        for (Payment visit : visits) {

            assertEquals(
                    PaymentStatus.INITIATED,
                    visit.getStatus());

            assertNull(visit.getPaidAt());
            assertNull(visit.getGatewayRef());
            assertNull(visit.getGatewayPaymentIntentId());
            assertNull(visit.getReceiptReference());
        }
    }

    private static RecurringPaymentAllocation allocation(
            String bookingId,
            Instant accepted,
            Instant due) {

        return new RecurringPaymentAllocation(
                bookingId,
                "customer-1",
                "provider-1",
                "category-1",
                new BigDecimal("5000.00"),
                "LKR",
                new BigDecimal("0.10"),
                new BigDecimal("500.00"),
                accepted.minusSeconds(60),
                accepted,
                due);
    }
}
