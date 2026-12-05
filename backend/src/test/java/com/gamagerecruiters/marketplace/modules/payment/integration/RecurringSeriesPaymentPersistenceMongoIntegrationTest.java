package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.service.RecurringPaymentPlanService;
import com.gamagerecruiters.marketplace.modules.payment.service.RecurringSeriesPaymentPersistenceService;
import com.gamagerecruiters.marketplace.modules.payment.service.StripeCheckoutReservationService;

@Tag("integration")
@EnabledIfSystemProperty(
        named = "WP07_LOCAL_REPLICA_TESTS",
        matches = "true")
class RecurringSeriesPaymentPersistenceMongoIntegrationTest {

    private static final String PREFIX = "wp07_series_atomic_";

    private MongoClient client;
    private MongoTemplate mongoTemplate;
    private String databaseName;

    private RecurringPaymentPlanService planService;
    private RecurringSeriesPaymentPersistenceService service;

    private RecurringPaymentPlan plan;

    @BeforeEach
    void setUp() {

        databaseName = PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://127.0.0.1:27018/"
                + "?replicaSet=wp07test"
                + "&directConnection=true"
                + "&serverSelectionTimeoutMS=5000");

        SimpleMongoClientDatabaseFactory factory =
                new SimpleMongoClientDatabaseFactory(
                        client, databaseName);

        mongoTemplate = new MongoTemplate(factory);

        // Create collections before opening transactions.
        mongoTemplate.createCollection(Payment.class);
        mongoTemplate.createCollection(RecurringSeriesPayment.class);

        MongoTransactionManager transactionManager =
                new MongoTransactionManager(factory);

        planService = mock(RecurringPaymentPlanService.class);

        service = new RecurringSeriesPaymentPersistenceService(
                mongoTemplate,
                transactionManager,
                planService);

        Instant acceptedAt = Instant.now().minusSeconds(60);
        Instant dueAt = acceptedAt.plusSeconds(86400);

        plan = new RecurringPaymentPlan(
                "series-1",
                "customer-1",
                "LKR",
                dueAt,
                List.of(
                        allocation("booking-1", acceptedAt, dueAt),
                        allocation("booking-2", acceptedAt, dueAt),
                        allocation("booking-3", acceptedAt, dueAt)));

        when(planService.buildPlan("series-1", "customer-1"))
                .thenReturn(plan);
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
    void persistsSeriesAndAllVisitPayments() {

        RecurringSeriesPayment result = createSeries();

        assertNotNull(result);

        assertEquals(1, seriesCount());
        assertEquals(3, visitCount());

        RecurringSeriesPayment stored = mongoTemplate.findById(
                result.id(), RecurringSeriesPayment.class);

        assertNotNull(stored);
        assertEquals(result.id(), stored.id());

        assertEquals(
                RecurringSeriesPayment.Status.INITIATED,
                stored.status());

        for (RecurringPaymentAllocation allocation
                : plan.allocations()) {

            Payment visit = mongoTemplate.findById(
                    BookingPaymentIdentity.initialPaymentId(
                            allocation.bookingId()),
                    Payment.class);

            assertNotNull(visit);

            assertEquals(result.id(),
                    visit.getRecurringSeriesPaymentId());

            assertEquals(PaymentStatus.INITIATED,
                    visit.getStatus());

            assertNull(visit.getGatewayRef());
            assertNull(visit.getGatewayPaymentIntentId());
            assertNull(visit.getPaidAt());
        }
    }

    @Test
    void preservesVisitFinancialSnapshots() {

        RecurringSeriesPayment result = createSeries();

        assertEquals(new BigDecimal("15000.00"),
                result.totalAmount());

        for (Payment visit : mongoTemplate.findAll(Payment.class)) {

            assertEquals("customer-1", visit.getCustomerId());
            assertEquals("category-1", visit.getCategoryId());
            assertEquals("LKR", visit.getCurrency());

            assertEquals(new BigDecimal("5000.00"),
                    visit.getAmount());

            assertEquals(new BigDecimal("0.10"),
                    visit.getCommissionRate());

            assertEquals(new BigDecimal("500.00"),
                    visit.getCommissionAmount());

            assertEquals(new BigDecimal("0.00"),
                    visit.getRefundedAmount());
        }
    }

    @Test
    void rejectsDuplicateSeriesWithoutCreatingMorePayments() {

        RecurringSeriesPayment original = createSeries();

        assertThrows(IllegalStateException.class,
                this::createSeries);

        assertEquals(1, seriesCount());
        assertEquals(3, visitCount());

        assertNotNull(mongoTemplate.findById(
                original.id(), RecurringSeriesPayment.class));
    }

    @Test
    void rejectsExistingIndividualPaymentWithoutPartialWrites() {

        Payment existing = individualPayment(
                "legacy-payment", "booking-2");

        mongoTemplate.insert(existing);

        assertThrows(IllegalStateException.class,
                this::createSeries);

        assertEquals(0, seriesCount());
        assertEquals(1, visitCount());

        Payment stored = mongoTemplate.findById(
                existing.getId(), Payment.class);

        assertNotNull(stored);
        assertNull(stored.getRecurringSeriesPaymentId());
    }

    @Test
    void rollsBackAllWritesWhenLaterVisitInsertConflicts() {

        // Deliberately inconsistent historical fixture:
        // deterministic ID conflicts, but bookingId lookup does not.
        String conflictingId =
                BookingPaymentIdentity.initialPaymentId("booking-3");

        Payment existing = individualPayment(
                conflictingId, "different-booking");

        mongoTemplate.insert(existing);

        assertThrows(
                org.springframework.dao.DuplicateKeyException.class,
                this::createSeries);

        assertEquals(0, seriesCount());
        assertEquals(1, visitCount());

        assertNull(mongoTemplate.findById(
                BookingPaymentIdentity.initialPaymentId("booking-1"),
                Payment.class));

        assertNull(mongoTemplate.findById(
                BookingPaymentIdentity.initialPaymentId("booking-2"),
                Payment.class));

        Payment preserved = mongoTemplate.findById(
                conflictingId, Payment.class);

        assertNotNull(preserved);

        assertEquals("different-booking",
                preserved.getBookingId());

        assertNull(preserved.getRecurringSeriesPaymentId());
    }

    @Test
    void allowsOnlyOneConcurrentSeriesCreation() throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> task = () -> {

            ready.countDown();

            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start timeout");
            }

            try {
                createSeries();
                return true;
            } catch (IllegalStateException
                    | org.springframework.dao.DataAccessException conflict) {
                return false;
            }
        };

        try {
            Future<Boolean> first = executor.submit(task);
            Future<Boolean> second = executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            int successes =
                    (first.get(20, TimeUnit.SECONDS) ? 1 : 0)
                    + (second.get(20, TimeUnit.SECONDS) ? 1 : 0);

            assertEquals(1, successes);

            assertEquals(1, seriesCount());
            assertEquals(3, visitCount());

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(executor.awaitTermination(
                    10, TimeUnit.SECONDS));
        }
    }

    @Test
    void preventsIndividualReservationForSeriesVisit() {

        RecurringSeriesPayment result = createSeries();

        String visitId =
                BookingPaymentIdentity.initialPaymentId("booking-1");

        StripeCheckoutReservationService reservationService =
                new StripeCheckoutReservationService(mongoTemplate);

        assertNull(reservationService.tryReserve(visitId));

        Payment stored = mongoTemplate.findById(
                visitId, Payment.class);

        assertNotNull(stored);

        assertEquals(result.id(),
                stored.getRecurringSeriesPaymentId());

        assertNull(stored.getCheckoutReservationToken());
        assertNull(stored.getCheckoutReservedAt());
        assertNull(stored.getCheckoutSubmissionStarted());
    }

    @Test
    void preservesIndividualCheckoutReservationBehaviour() {

        Payment existing = individualPayment(
                "individual-payment", "individual-booking");

        mongoTemplate.insert(existing);

        StripeCheckoutReservationService reservationService =
                new StripeCheckoutReservationService(mongoTemplate);

        String token = reservationService.tryReserve(
                existing.getId());

        assertNotNull(token);

        assertTrue(reservationService.markSubmissionStarted(
                existing.getId(), token));

        Payment stored = mongoTemplate.findById(
                existing.getId(), Payment.class);

        assertNotNull(stored);
        assertNull(stored.getRecurringSeriesPaymentId());

        assertEquals(token,
                stored.getCheckoutReservationToken());

        assertEquals(Boolean.TRUE,
                stored.getCheckoutSubmissionStarted());
    }

    private RecurringSeriesPayment createSeries() {
        return service.createInitialPayment(
                "series-1", "customer-1");
    }

    private long seriesCount() {
        return mongoTemplate.getCollection(
                "recurring_series_payments").countDocuments();
    }

    private long visitCount() {
        return mongoTemplate.getCollection(
                "payments").countDocuments();
    }

    private static RecurringPaymentAllocation allocation(
            String bookingId,
            Instant acceptedAt,
            Instant dueAt) {

        return new RecurringPaymentAllocation(
                bookingId,
                "customer-1",
                "provider-1",
                "category-1",
                new BigDecimal("5000.00"),
                "LKR",
                new BigDecimal("0.10"),
                new BigDecimal("500.00"),
                acceptedAt.minusSeconds(60),
                acceptedAt,
                dueAt);
    }

    private static Payment individualPayment(
            String paymentId,
            String bookingId) {

        Payment payment = new Payment();

        payment.setId(paymentId);
        payment.setBookingId(bookingId);
        payment.setCustomerId("customer-1");
        payment.setCategoryId("category-1");
        payment.setAmount(new BigDecimal("5000.00"));
        payment.setCurrency("LKR");
        payment.setCommissionRate(new BigDecimal("0.10"));
        payment.setCommissionAmount(new BigDecimal("500.00"));
        payment.setRefundedAmount(new BigDecimal("0.00"));
        payment.setStatus(PaymentStatus.INITIATED);
        payment.setCreatedAt(Instant.now());
        payment.setUpdatedAt(Instant.now());

        return payment;
    }
}
