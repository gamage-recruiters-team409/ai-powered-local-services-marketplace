package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingCancellationServiceImpl;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingNotifier;
import com.gamagerecruiters.marketplace.modules.booking.service.CancellationPolicy;
import com.gamagerecruiters.marketplace.modules.booking.service.CancellationTracker;
import com.gamagerecruiters.marketplace.modules.booking.service.PaidCancellationPolicy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationPolicySnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.port.CancellationSettlementPort;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacadeImpl;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingPaymentPolicy;
import com.gamagerecruiters.marketplace.modules.booking.service.CancellationSettlementJob;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationSettlementAdapter;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationSettlementService;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationValidationService;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingFinancialSnapshotService;
import com.gamagerecruiters.marketplace.modules.payment.service.CancellationRefundCalculator;
import com.gamagerecruiters.marketplace.modules.payment.service.PaymentPersistenceService;

/**
 * Verifies the actual WP05 cancellation handoff to WP07
 * against an isolated local MongoDB replica set.
 *
 * Settlement acceptance is verified independently of
 * subsequent refund and penalty execution.
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "WP07_LOCAL_REPLICA_TESTS", matches = "(?i)true")
class BookingCancellationSettlementMongoIntegrationTest {

    private static final String DATABASE_PREFIX = "wp07_cancellation_integration_";

    private static final String CUSTOMER = "customer-001";
    private static final String PROVIDER = "provider-001";
    private static final String CURRENCY = "LKR";

    private static final BigDecimal AMOUNT = new BigDecimal("10000.00");

    private static final BigDecimal COMMISSION = new BigDecimal("1000.00");

    private static final BigDecimal RATE = new BigDecimal("0.10");

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private MongoClient client;
    private MongoTemplate template;
    private String databaseName;

    private BookingRepository bookingRepository;
    private PaymentRepository paymentRepository;

    private BookingCancellationSettlementRepository settlementRepository;

    private BookingCancellationSettlementAdapter adapter;

    private CancellationSettlementJob job;

    @BeforeEach
    void setUp() {

        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://127.0.0.1:27018/"
                        + "?replicaSet=wp07test"
                        + "&serverSelectionTimeoutMS=5000");

        template = new MongoTemplate(client, databaseName);

        template.createCollection(Booking.class);
        template.createCollection(Payment.class);
        template.createCollection(
                BookingCancellationSettlement.class);

        MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

        bookingRepository = factory.getRepository(BookingRepository.class);

        paymentRepository = factory.getRepository(PaymentRepository.class);

        settlementRepository = factory.getRepository(
                BookingCancellationSettlementRepository.class);

        BookingFacadeImpl bookingFacade = new BookingFacadeImpl(
                bookingRepository,
                new BookingPaymentPolicy(15, 15));

        PaymentPersistenceService paymentPersistenceService = new PaymentPersistenceService(paymentRepository);

        BookingFinancialSnapshotService financialSnapshotService = new BookingFinancialSnapshotService(
                paymentPersistenceService,
                bookingFacade);

        BookingCancellationValidationService validationService = new BookingCancellationValidationService(
                bookingFacade,
                financialSnapshotService,
                new CancellationRefundCalculator());

        BookingCancellationSettlementService settlementService = new BookingCancellationSettlementService(
                settlementRepository,
                validationService);

        adapter = new BookingCancellationSettlementAdapter(
                settlementService);

        StaticListableBeanFactory beans = new StaticListableBeanFactory();

        beans.addBean("wp07CancellationSettlementAdapter", adapter);

        job = new CancellationSettlementJob(
                template,
                beans.getBeanProvider(
                        CancellationSettlementPort.class),
                true);
    }

    @AfterEach
    void tearDown() {

        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();

        if (client == null) {
            return;
        }

        try {
            if (databaseName != null
                    && databaseName.startsWith(DATABASE_PREFIX)) {

                client.getDatabase(databaseName).drop();
            }
        } finally {
            client.close();
        }
    }

    @Test
    void acceptsFullCustomerRefund() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 30, 100, 0);

        seedCapturedPayment(booking);

        assertAccepted(booking, "10000.00", "0.00");
    }

    @Test
    void acceptsPartialCustomerRefund() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 12, 50, 0);

        seedCapturedPayment(booking);

        assertAccepted(booking, "5000.00", "0.00");
    }

    @Test
    void acceptsZeroRefundCustomerCancellation() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 3, 0, 0);

        seedCapturedPayment(booking);

        assertAccepted(booking, "0.00", "0.00");
    }

    @Test
    void acceptsProviderRefundAndPenalty() {

        Booking booking = seedCancellation(
                BookingParty.PROVIDER, 30, 100, 30);

        seedCapturedPayment(booking);

        assertAccepted(booking, "10000.00", "3000.00");
    }

    @Test
    void retriesWhenCapturedPaymentIsInitiallyMissing() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 30, 100, 0);

        CancellationSettlementJob.Result first = job.run();

        assertEquals(1, first.failed());
        assertEquals(0, first.accepted());
        assertEquals(0L, settlementRepository.count());

        assertEquals(
                CancellationSettlementStatus.PENDING,
                storedSnapshot(booking).settlementStatus());

        seedCapturedPayment(booking);

        // The recovered payment must not bypass the retry back-off.
        assertEquals(0, job.run().accepted());
        assertEquals(0L, settlementRepository.count());

        // Simulate the retry becoming due without sleeping.
        template.updateFirst(
                new org.springframework.data.mongodb.core.query.Query(
                        org.springframework.data.mongodb.core.query.Criteria
                                .where("id").is(booking.getId())),
                new org.springframework.data.mongodb.core.query.Update()
                        .set("settlementNextAttemptAt",
                                Instant.now().minusSeconds(1)),
                Booking.class);

        assertAccepted(booking, "10000.00", "0.00");
    }

    @Test
    void repeatedJobDoesNotCreateDuplicateSettlement() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 12, 50, 0);

        seedCapturedPayment(booking);

        assertAccepted(booking, "5000.00", "0.00");

        assertEquals(0, job.run().accepted());
        assertEquals(1L, settlementRepository.count());
    }

    @Test
    void concurrentHandoffsCreateOnlyOneSettlement() throws Exception {

        Booking booking = seedCancellation(
                BookingParty.PROVIDER, 30, 100, 30);

        seedCapturedPayment(booking);

        var executor = java.util.concurrent.Executors
                .newFixedThreadPool(2);

        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var seconds = java.util.concurrent.TimeUnit.SECONDS;

        java.util.concurrent.Callable<Void> handoff = () -> {
            ready.countDown();

            if (!start.await(10, seconds)) {
                throw new IllegalStateException("Concurrent start timed out");
            }

            adapter.settleBookingCancellation(
                    booking.getId(),
                    AMOUNT,
                    money("3000.00"),
                    key(booking));

            return null;
        };

        try {
            var first = executor.submit(handoff);
            var second = executor.submit(handoff);

            assertTrue(ready.await(10, seconds));
            start.countDown();

            first.get(15, seconds);
            second.get(15, seconds);

            assertEquals(1L, settlementRepository.count());

            BookingCancellationSettlement settlement =
                    storedSettlement(booking);

            assertEquals(key(booking), settlement.getIdempotencyKey());
            assertMoney("10000.00", settlement.getRefundAmount());
            assertMoney("3000.00", settlement.getPenaltyAmount());

            // Recover the booking acknowledgment without another settlement.
            assertAccepted(booking, "10000.00", "3000.00");

            assertEquals(0, job.run().accepted());
            assertEquals(1L, settlementRepository.count());

        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, seconds));
        }
    }

    @Test
    void repeatedHandoffReusesDurableSettlement() {

        Booking booking = seedCancellation(
                BookingParty.PROVIDER, 30, 100, 30);

        seedCapturedPayment(booking);

        assertAccepted(booking, "10000.00", "3000.00");

        adapter.settleBookingCancellation(
                booking.getId(),
                AMOUNT,
                money("3000.00"),
                key(booking));

        assertEquals(1L, settlementRepository.count());

        BookingCancellationSettlement settlement = storedSettlement(booking);

        assertMoney("10000.00", settlement.getRefundAmount());
        assertMoney("3000.00", settlement.getPenaltyAmount());
        assertEquals(key(booking), settlement.getIdempotencyKey());
    }

    @Test
    void rejectsConflictingRepeatedHandoff() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 12, 50, 0);

        seedCapturedPayment(booking);

        assertAccepted(booking, "5000.00", "0.00");

        assertThrows(
                IllegalStateException.class,
                () -> adapter.settleBookingCancellation(
                        booking.getId(),
                        AMOUNT,
                        ZERO,
                        key(booking)));

        assertEquals(1L, settlementRepository.count());

        assertMoney(
                "5000.00",
                storedSettlement(booking).getRefundAmount());
    }

    @Test
    void recoversWhenSettlementWasRegisteredBeforeBookingAcknowledgment() {

        Booking booking = seedCancellation(
                BookingParty.CUSTOMER, 12, 50, 0);

        seedCapturedPayment(booking);

        // Simulate successful WP07 persistence followed by
        // interruption before WP05 acknowledges acceptance.
        adapter.settleBookingCancellation(
                booking.getId(),
                money("5000.00"),
                ZERO,
                key(booking));

        assertEquals(1L, settlementRepository.count());

        assertEquals(
                CancellationSettlementStatus.PENDING,
                storedSnapshot(booking).settlementStatus());

        assertAccepted(booking, "5000.00", "0.00");
    }

    @Test
    void acceptsActualCustomerCancellation() {

        Booking booking = cancelThroughProductionService(
                BookingParty.CUSTOMER);

        assertAccepted(booking, "10000.00", "0.00");

        assertEquals(0, job.run().accepted());
        assertEquals(1L, settlementRepository.count());
    }

    @Test
    void acceptsActualProviderCancellation() {

        Booking booking = cancelThroughProductionService(
                BookingParty.PROVIDER);

        assertAccepted(booking, "10000.00", "3000.00");

        assertEquals(0, job.run().accepted());
        assertEquals(1L, settlementRepository.count());
    }

    private Booking cancelThroughProductionService(
            BookingParty party) {

        Booking booking = seedCancellation(party, 30, 100,
                party == BookingParty.PROVIDER ? 30 : 0);

        // Restore the fixture to its confirmed, pre-cancellation state.
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setCancellationSettlement(null);
        booking.getTimeline().remove(
                booking.getTimeline().size() - 1);

        booking = bookingRepository.save(booking);

        seedCapturedPayment(booking);

        PlatformSettingsService settings =
                mock(PlatformSettingsService.class);

        when(settings.getInt(anyString(), anyInt()))
                .thenReturn(30);

        BookingCancellationServiceImpl cancellationService =
                new BookingCancellationServiceImpl(
                        bookingRepository,
                        mock(CancellationTracker.class),
                        new CancellationPolicy(30, 3, 5, 7, 1),
                        mock(BookingNotifier.class),
                        new PaidCancellationPolicy(settings));

        String userId = party == BookingParty.CUSTOMER
                ? CUSTOMER : PROVIDER;

        Role role = party == BookingParty.CUSTOMER
                ? Role.CUSTOMER : Role.PROVIDER;

        UserPrincipal principal = new UserPrincipal(
                userId, userId + "@test.local", role);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        principal, null, principal.getAuthorities()));

        try {
            String termsId = cancellationService
                    .preview(booking.getId())
                    .paid().termsId();

            cancellationService.cancel(
                    booking.getId(),
                    new CancelBookingRequest(
                            BookingCancelReason.OTHER,
                            "Integration test cancellation",
                            termsId));
        } finally {
            SecurityContextHolder.clearContext();
        }

        Booking persisted = bookingRepository
                .findById(booking.getId()).orElseThrow();

        assertEquals(
                party == BookingParty.CUSTOMER
                        ? BookingStatus.CANCELLED_BY_CUSTOMER
                        : BookingStatus.CANCELLED_BY_PROVIDER,
                persisted.getStatus());

        assertNotNull(persisted.getCancellationSettlement());

        assertEquals(
                CancellationSettlementStatus.PENDING,
                persisted.getCancellationSettlement()
                        .settlementStatus());

        assertEquals(0L, settlementRepository.count());

        return persisted;
    }

    private Booking seedCancellation(
            BookingParty party,
            long hoursBeforeStart,
            int refundPercent,
            int penaltyPercent) {

        // MongoDB stores instants with millisecond precision.
        Instant cancelledAt = Instant.now()
                .minusSeconds(60)
                .truncatedTo(ChronoUnit.MILLIS);

        Instant slotStart = cancelledAt.plus(
                Duration.ofHours(hoursBeforeStart));

        Instant createdAt = cancelledAt.minus(
                Duration.ofDays(2));

        Instant acceptedAt = cancelledAt.minus(
                Duration.ofDays(1));

        Instant confirmedAt = acceptedAt.plusSeconds(60);

        BookingStatus cancelledStatus = party == BookingParty.CUSTOMER
                ? BookingStatus.CANCELLED_BY_CUSTOMER
                : BookingStatus.CANCELLED_BY_PROVIDER;

        String cancelledBy = party == BookingParty.CUSTOMER
                ? CUSTOMER
                : PROVIDER;

        Booking booking = new Booking();

        booking.setRef("BK-CANCEL-" + UUID.randomUUID());
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setListingId("listing-001");

        booking.setSlotStart(slotStart);
        booking.setSlotEnd(slotStart.plus(Duration.ofHours(1)));
        booking.setDurationMinutes(60);

        booking.setCreatedAt(createdAt);
        booking.setUpdatedAt(cancelledAt);
        booking.setAcceptedAt(acceptedAt);
        booking.setPaymentDueAt(acceptedAt.plusSeconds(900));

        booking.setPriceSnapshot(
                new BookingPriceSnapshot(
                        "Home Cleaning",
                        "category-001",
                        "FIXED",
                        AMOUNT,
                        List.of(),
                        AMOUNT,
                        CURRENCY,
                        RATE,
                        60,
                        createdAt));

        booking.setStatus(cancelledStatus);

        booking.getTimeline().add(
                new BookingStatusChange(
                        null,
                        BookingStatus.PENDING_PROVIDER,
                        createdAt,
                        CUSTOMER,
                        "Booking requested"));

        booking.getTimeline().add(
                new BookingStatusChange(
                        BookingStatus.PENDING_PROVIDER,
                        BookingStatus.AWAITING_PAYMENT,
                        acceptedAt,
                        PROVIDER,
                        "Booking accepted"));

        booking.getTimeline().add(
                new BookingStatusChange(
                        BookingStatus.AWAITING_PAYMENT,
                        BookingStatus.CONFIRMED,
                        confirmedAt,
                        BookingStatusChange.SYSTEM,
                        "Payment confirmed"));

        booking.getTimeline().add(
                new BookingStatusChange(
                        BookingStatus.CONFIRMED,
                        cancelledStatus,
                        cancelledAt,
                        cancelledBy,
                        "Booking cancelled"));

        booking.setCancellationSettlement(
                new CancellationFinancialSnapshot(
                        party,
                        cancelledAt,
                        BigDecimal.valueOf(hoursBeforeStart)
                                .setScale(2),
                        AMOUNT,
                        CURRENCY,
                        refundPercent,
                        percentage(refundPercent),
                        penaltyPercent,
                        percentage(penaltyPercent),
                        new CancellationPolicySnapshot(
                                24, 6, 50, 30),
                        CancellationSettlementStatus.PENDING,
                        null));

        return bookingRepository.save(booking);
    }

    private void seedCapturedPayment(Booking booking) {

        Payment payment = new Payment();

        payment.setId("payment-" + UUID.randomUUID());
        payment.setBookingId(booking.getId());
        payment.setCustomerId(CUSTOMER);

        payment.setAmount(AMOUNT);
        payment.setCurrency(CURRENCY);
        payment.setCommissionRate(RATE);
        payment.setCommissionAmount(COMMISSION);
        payment.setRefundedAmount(ZERO);

        payment.setStatus(PaymentStatus.CAPTURED);

        payment.setGatewayRef("cs_test_" + UUID.randomUUID());

        payment.setGatewayPaymentIntentId(
                "pi_test_" + UUID.randomUUID());

        Instant paidAt = booking.getAcceptedAt().plusSeconds(60);

        payment.setCreatedAt(booking.getAcceptedAt());
        payment.setUpdatedAt(paidAt);
        payment.setPaidAt(paidAt);

        paymentRepository.insert(payment);
    }

    private void assertAccepted(
            Booking booking,
            String expectedRefund,
            String expectedPenalty) {

        CancellationSettlementJob.Result result = job.run();

        assertEquals(1, result.accepted());
        assertEquals(0, result.failed());

        CancellationFinancialSnapshot snapshot = storedSnapshot(booking);

        assertEquals(
                CancellationSettlementStatus.ACCEPTED,
                snapshot.settlementStatus());

        assertNotNull(snapshot.settlementAcceptedAt());

        BookingCancellationSettlement settlement = storedSettlement(booking);

        assertEquals(booking.getId(), settlement.getBookingId());
        assertEquals(key(booking), settlement.getIdempotencyKey());

        assertEquals(
                BookingCancellationSettlementStatus.PENDING,
                settlement.getStatus());

        assertMoney(expectedRefund, settlement.getRefundAmount());
        assertMoney(expectedPenalty, settlement.getPenaltyAmount());

        assertMoney(expectedRefund, snapshot.refundAmount());
        assertMoney(expectedPenalty, snapshot.penaltyAmount());

        assertEquals(1L, settlementRepository.count());

        assertNull(
                SecurityContextHolder.getContext()
                        .getAuthentication());

        assertNull(RequestContextHolder.getRequestAttributes());
    }

    private CancellationFinancialSnapshot storedSnapshot(
            Booking booking) {

        return bookingRepository.findById(booking.getId())
                .orElseThrow()
                .getCancellationSettlement();
    }

    private BookingCancellationSettlement storedSettlement(
            Booking booking) {

        return settlementRepository.findById(booking.getId())
                .orElseThrow();
    }

    private static String key(Booking booking) {
        return "cancel-" + booking.getId();
    }

    private static BigDecimal percentage(int percent) {

        return AMOUNT.multiply(BigDecimal.valueOf(percent))
                .movePointLeft(2)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }

    private static void assertMoney(
            String expected,
            BigDecimal actual) {

        assertNotNull(actual);
        assertEquals(0, money(expected).compareTo(actual));
    }
}