package com.gamagerecruiters.marketplace.modules.booking.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationPolicySnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.port.CancellationSettlementPort;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingCancellationService;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.CancellationSettlementJob;
import com.gamagerecruiters.marketplace.modules.booking.service.TrustedBookingSystemCall;

/**
 * Paid cancellation → durable hand-over to WP07 against a real MongoDB (Testcontainers): the snapshot is saved with
 * the cancellation, the job retries after a failure, never marks twice, and survives two runs at the same time.
 * WP07 is a recording fake here (its own idempotency is tested in the payment module). Requires Docker; skip with
 * -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class CancellationSettlementMongoIntegrationTest {

    private static final String CUSTOMER = "cust-settle";
    private static final String PROVIDER = "prov-settle";

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
        // Only the jobs created in this test may hand over settlements.
        registry.add("booking.cancellation-settlement.enabled", () -> "false");
    }

    @BeforeAll
    static void startContainer() {
        if (!mongoDBContainer.isRunning()) {
            mongoDBContainer.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingCancellationService cancellationService;

    @Autowired
    private BookingFacade bookingFacade;

    /** WP07 fake: records every call (key and amounts); can fail, or wait at a latch. */
    static final class FakeWp07 implements CancellationSettlementPort {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final Set<String> rejected = ConcurrentHashMap.newKeySet();
        volatile int failuresLeft;
        volatile CountDownLatch gate;

        @Override
        public void settleBookingCancellation(String bookingId, BigDecimal refundAmount, BigDecimal penaltyAmount,
                                              String idempotencyKey) {
            // WP07 requires: background thread, no logged-in user, no HTTP request.
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            assertThat(RequestContextHolder.getRequestAttributes()).isNull();
            calls.add(bookingId + "|" + refundAmount.toPlainString() + "|" + penaltyAmount.toPlainString() + "|"
                    + idempotencyKey);
            if (rejected.contains(bookingId)) {
                throw new IllegalStateException("WP07 refused this settlement");
            }
            if (failuresLeft > 0) {
                failuresLeft--;
                throw new IllegalStateException("WP07 temporarily unavailable");
            }
            CountDownLatch latch = gate;
            if (latch != null) {
                latch.countDown();
                try {
                    latch.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private FakeWp07 wp07;

    @BeforeEach
    void setUp() {
        RequestContextHolder.resetRequestAttributes();
        mongoTemplate.remove(new Query(), Booking.class);
        wp07 = new FakeWp07();
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private CancellationSettlementJob job(CancellationSettlementPort port) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (port != null) {
            beans.addBean("wp07", port);
        }
        return new CancellationSettlementJob(mongoTemplate, beans.getBeanProvider(CancellationSettlementPort.class),
                true);
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    /** A paid (CONFIRMED) booking starting {@code beforeStart} from now, LKR 6500. */
    private Booking confirmedBooking(Duration beforeStart) {
        Instant now = Instant.now();
        Booking booking = new Booking();
        booking.setRef("BK-SETTLE-" + System.nanoTime());
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setListingId("listing-1");
        booking.setSlotStart(now.plus(beforeStart));
        booking.setSlotEnd(now.plus(beforeStart).plus(Duration.ofHours(2)));
        booking.setDurationMinutes(120);
        booking.setPriceSnapshot(new BookingPriceSnapshot("Home Cleaning", "cat-1", "FIXED", new BigDecimal("6500.00"),
                List.of(), new BigDecimal("6500.00"), "LKR", new BigDecimal("0.10"), 120, now));
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setCreatedAt(now.minus(Duration.ofDays(2)));
        booking.setUpdatedAt(now.minus(Duration.ofDays(1)));
        booking.getTimeline().add(new BookingStatusChange(null, BookingStatus.PENDING_PROVIDER,
                now.minus(Duration.ofDays(2)), CUSTOMER, "Booking requested"));
        booking.getTimeline().add(new BookingStatusChange(BookingStatus.PENDING_PROVIDER,
                BookingStatus.AWAITING_PAYMENT, now.minus(Duration.ofDays(2)), PROVIDER, "Accepted"));
        booking.getTimeline().add(new BookingStatusChange(BookingStatus.AWAITING_PAYMENT, BookingStatus.CONFIRMED,
                now.minus(Duration.ofDays(1)), BookingStatusChange.SYSTEM, "Payment confirmed"));
        return bookingRepository.save(booking);
    }

    /** As the frontend does: open the cancellation preview, then confirm its money terms. */
    private void cancelAsConfirmed(String bookingId, BookingCancelReason reason) {
        String termsId = cancellationService.preview(bookingId).paid().termsId();
        cancellationService.cancel(bookingId, new CancelBookingRequest(reason, null, termsId));
    }

    /** "Time passes": every deferred retry becomes due now. */
    private void makeRetriesDue() {
        mongoTemplate.updateMulti(new Query(), new Update().set("settlementNextAttemptAt", Instant.now().minusSeconds(1)),
                Booking.class);
    }

    private CancellationFinancialSnapshot storedSnapshot(String bookingId) {
        return mongoTemplate.findById(bookingId, Booking.class).getCancellationSettlement();
    }

    @Test
    @DisplayName("Customer cancels a paid booking → snapshot saved PENDING with the status; job hands it over → ACCEPTED")
    void customerCancellationHandedOver() {
        Booking booking = confirmedBooking(Duration.ofHours(10));
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.CHANGE_OF_PLANS);
        SecurityContextHolder.clearContext();

        Booking cancelled = mongoTemplate.findById(booking.getId(), Booking.class);
        assertThat(cancelled.getStatus()).isEqualTo(BookingStatus.CANCELLED_BY_CUSTOMER);
        CancellationFinancialSnapshot saved = cancelled.getCancellationSettlement();
        assertThat(saved.settlementStatus()).isEqualTo(CancellationSettlementStatus.PENDING);
        assertThat(saved.refundPercent()).isEqualTo(50);
        assertThat(saved.refundAmount()).isEqualByComparingTo("3250.00");
        assertThat(saved.penaltyAmount()).isEqualByComparingTo("0.00");
        assertThat(saved.policy().partialRefundPercent()).isEqualTo(50);

        CancellationSettlementJob.Result result = job(wp07).run();

        assertThat(result.accepted()).isEqualTo(1);
        assertThat(wp07.calls).containsExactly(booking.getId() + "|3250.00|0.00|cancel-" + booking.getId());
        CancellationFinancialSnapshot accepted = storedSnapshot(booking.getId());
        assertThat(accepted.settlementStatus()).isEqualTo(CancellationSettlementStatus.ACCEPTED);
        assertThat(accepted.settlementAcceptedAt()).isNotNull();
        assertThat(accepted.refundAmount()).isEqualByComparingTo("3250.00");

        // WP07 reads the same snapshot through the agreed read contract.
        var info = TrustedBookingSystemCall.run(TrustedBookingSystemCall.Purpose.PAYMENT_PROCESSING,
                () -> bookingFacade.getCancellationInfo(booking.getId()));
        assertThat(info.unpaidCancellation()).isFalse();
        assertThat(info.financialSnapshot().refundAmount()).isEqualByComparingTo("3250.00");

        // Nothing left to hand over: a later run does not call WP07 again.
        assertThat(job(wp07).run().accepted()).isZero();
        assertThat(wp07.calls).hasSize(1);
    }

    @Test
    @DisplayName("Provider cancels a paid booking → 100% refund + 30% penalty handed over")
    void providerCancellationPenalty() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(PROVIDER, Role.PROVIDER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.EMERGENCY);
        SecurityContextHolder.clearContext();

        job(wp07).run();

        assertThat(wp07.calls).containsExactly(booking.getId() + "|6500.00|1950.00|cancel-" + booking.getId());
        assertThat(storedSnapshot(booking.getId()).settlementStatus()).isEqualTo(CancellationSettlementStatus.ACCEPTED);
    }

    @Test
    @DisplayName("WP07 fails → stays PENDING; the next run retries with the same key and amounts → ACCEPTED")
    void retryAfterFailure() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.CHANGE_OF_PLANS);
        SecurityContextHolder.clearContext();
        wp07.failuresLeft = 1;

        CancellationSettlementJob.Result first = job(wp07).run();
        assertThat(first.failed()).isEqualTo(1);
        Booking afterFailure = mongoTemplate.findById(booking.getId(), Booking.class);
        assertThat(afterFailure.getCancellationSettlement().settlementStatus())
                .isEqualTo(CancellationSettlementStatus.PENDING);
        assertThat(afterFailure.getSettlementAttempts()).isEqualTo(1);
        assertThat(afterFailure.getSettlementNextAttemptAt()).isAfter(Instant.now());

        // Not due yet: the next run leaves it alone.
        assertThat(job(wp07).run()).isEqualTo(new CancellationSettlementJob.Result(0, 0, 0));
        assertThat(wp07.calls).hasSize(1);

        makeRetriesDue();
        CancellationSettlementJob.Result second = job(wp07).run();
        assertThat(second.accepted()).isEqualTo(1);
        assertThat(wp07.calls).hasSize(2).containsOnly(booking.getId() + "|6500.00|0.00|cancel-" + booking.getId());
        assertThat(storedSnapshot(booking.getId()).settlementStatus()).isEqualTo(CancellationSettlementStatus.ACCEPTED);
    }

    @Test
    @DisplayName("More than 50 pending and the oldest 50 keep failing → newer settlements are still handed over")
    void failingBatchDoesNotStarveNewerSettlements() {
        Instant now = Instant.now();
        List<String> failing = new ArrayList<>();
        List<String> healthy = new ArrayList<>();
        for (int i = 0; i < CancellationSettlementJob.BATCH_SIZE + 5; i++) {
            Booking booking = confirmedBooking(Duration.ofHours(30));
            booking.setStatus(BookingStatus.CANCELLED_BY_CUSTOMER);
            booking.setCancellationSettlement(new CancellationFinancialSnapshot(BookingParty.CUSTOMER, now,
                    new BigDecimal("30.00"), new BigDecimal("6500.00"), "LKR", 100, new BigDecimal("6500.00"), 0,
                    new BigDecimal("0.00"), new CancellationPolicySnapshot(24, 6, 50, 30),
                    CancellationSettlementStatus.PENDING, null));
            booking.setSettlementAttempts(0);
            // The oldest 50 waited longest, so they come first.
            booking.setSettlementNextAttemptAt(now.minus(Duration.ofMinutes(100 - i)));
            Booking saved = bookingRepository.save(booking);
            (i < CancellationSettlementJob.BATCH_SIZE ? failing : healthy).add(saved.getId());
        }
        wp07.rejected.addAll(failing); // e.g. WP07 validation keeps refusing these

        CancellationSettlementJob.Result first = job(wp07).run();
        assertThat(first.failed()).isEqualTo(CancellationSettlementJob.BATCH_SIZE);
        assertThat(first.accepted()).isZero();

        CancellationSettlementJob.Result second = job(wp07).run();
        assertThat(second.accepted()).isEqualTo(5);
        assertThat(second.failed()).isZero();
        healthy.forEach(id -> assertThat(storedSnapshot(id).settlementStatus())
                .isEqualTo(CancellationSettlementStatus.ACCEPTED));
        failing.forEach(id -> {
            Booking b = mongoTemplate.findById(id, Booking.class);
            assertThat(b.getCancellationSettlement().settlementStatus()).isEqualTo(CancellationSettlementStatus.PENDING);
            assertThat(b.getSettlementAttempts()).isEqualTo(1);
            assertThat(b.getSettlementNextAttemptAt()).isAfter(Instant.now());
        });

        // Still retried later with the same key and amounts, and handed over once WP07 accepts them.
        wp07.rejected.clear();
        makeRetriesDue();
        assertThat(job(wp07).run().accepted()).isEqualTo(CancellationSettlementJob.BATCH_SIZE);
        assertThat(wp07.calls).hasSize(2 * CancellationSettlementJob.BATCH_SIZE + 5);
    }

    @Test
    @DisplayName("Confirming after the 24 h boundary passed (stale preview) → 409, status and snapshot unchanged")
    void staleTermsRefusedOnRealDatabase() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(CUSTOMER, Role.CUSTOMER);
        String termsId = cancellationService.preview(booking.getId()).paid().termsId();
        // The start moved closer while the window was open (same effect as the 24 h boundary passing).
        mongoTemplate.updateFirst(new Query(Criteria.where("id").is(booking.getId())),
                new Update().set("slotStart", Instant.now().plus(Duration.ofHours(10))), Booking.class);

        assertThatThrownBy(() -> cancellationService.cancel(booking.getId(),
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null, termsId)))
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode()).isEqualTo("CANCELLATION_TERMS_CHANGED"));
        SecurityContextHolder.clearContext();

        Booking unchanged = mongoTemplate.findById(booking.getId(), Booking.class);
        assertThat(unchanged.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(unchanged.getCancellationSettlement()).isNull();
        assertThat(job(wp07).run()).isEqualTo(new CancellationSettlementJob.Result(0, 0, 0));
    }

    @Test
    @DisplayName("WP07 not connected → the cancellation waits as PENDING and is handed over once WP07 is there")
    void waitsUntilWp07Connected() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.CHANGE_OF_PLANS);
        SecurityContextHolder.clearContext();

        assertThat(job(null).run().waiting()).isEqualTo(1);
        assertThat(storedSnapshot(booking.getId()).settlementStatus()).isEqualTo(CancellationSettlementStatus.PENDING);

        assertThat(job(wp07).run().accepted()).isEqualTo(1);
    }

    @Test
    @DisplayName("Two runs at the same time: both may call WP07 with the same key, but the booking is marked once")
    void concurrentRuns() throws Exception {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.CHANGE_OF_PLANS);
        SecurityContextHolder.clearContext();
        wp07.gate = new CountDownLatch(2); // both runs are inside the WP07 call before either marks

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<CancellationSettlementJob.Result> a = pool.submit(() -> job(wp07).run());
            Future<CancellationSettlementJob.Result> b = pool.submit(() -> job(wp07).run());
            int accepted = a.get(10, TimeUnit.SECONDS).accepted() + b.get(10, TimeUnit.SECONDS).accepted();

            assertThat(accepted).isEqualTo(1);
            assertThat(wp07.calls).hasSize(2)
                    .containsOnly(booking.getId() + "|6500.00|0.00|cancel-" + booking.getId());
            assertThat(storedSnapshot(booking.getId()).settlementStatus())
                    .isEqualTo(CancellationSettlementStatus.ACCEPTED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("A booking loaded before the hand-over cannot be saved over ACCEPTED (optimistic locking)")
    void staleSaveRefused() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancelAsConfirmed(booking.getId(), BookingCancelReason.CHANGE_OF_PLANS);
        SecurityContextHolder.clearContext();
        Booking stale = bookingRepository.findById(booking.getId()).orElseThrow();

        job(wp07).run();

        stale.setNotes("edited elsewhere");
        assertThatThrownBy(() -> bookingRepository.save(stale)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(storedSnapshot(booking.getId()).settlementStatus()).isEqualTo(CancellationSettlementStatus.ACCEPTED);
    }

    @Test
    @DisplayName("Unpaid cancellation stores no snapshot, so nothing is handed over")
    void unpaidNotHandedOver() {
        Booking booking = confirmedBooking(Duration.ofHours(30));
        booking.setStatus(BookingStatus.AWAITING_PAYMENT);
        booking.getTimeline().remove(2);
        Booking unpaid = bookingRepository.save(booking);
        loginAs(CUSTOMER, Role.CUSTOMER);
        cancellationService.cancel(unpaid.getId(), new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null));
        SecurityContextHolder.clearContext();

        assertThat(storedSnapshot(unpaid.getId())).isNull();
        assertThat(job(wp07).run()).isEqualTo(new CancellationSettlementJob.Result(0, 0, 0));
        assertThat(wp07.calls).isEmpty();
    }
}
