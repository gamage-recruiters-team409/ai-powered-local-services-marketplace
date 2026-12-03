package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

        client = MongoClients.create(
                "mongodb://127.0.0.1:27018/"
                + "?replicaSet=wp07test"
                + "&directConnection=true"
                + "&serverSelectionTimeoutMS=5000");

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
                currency);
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
