package com.gamagerecruiters.marketplace.modules.booking.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.availability.dto.UpdateAvailabilityRequest;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursRequest;
import com.gamagerecruiters.marketplace.modules.availability.service.AvailabilityService;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingAddress;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingSeries;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleRequest;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingAddressRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.RescheduleBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.RescheduleResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingRequestService;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingRescheduleService;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotService;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotServiceImpl;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.PriceSnapshotResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

/**
 * PR #116 review F2 (WP05-DEF-004): a pending reschedule proposal holds its time, so creating the proposal must be
 * serialised with booking creation and with other proposals for the same provider. Real MongoDB transactions and the
 * real provider booking guard; only WP03 listing data and WP02 provider approval are mocked (as in
 * BookingRequestIntegrationTest). The invariant checked everywhere: a held proposal and an open booking (or two held
 * proposals) never cover overlapping times of the same provider.
 * Requires Docker. Skip explicitly with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest(properties = "booking.creation.enabled=true")
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class RescheduleConcurrencyIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(RescheduleConcurrencyIntegrationTest.class);

    private static final String PROVIDER = "provider-f2";
    private static final long HOLD_MILLIS = 2_000;

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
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
    private BookingRequestService bookingRequestService;

    @Autowired
    private BookingRescheduleService rescheduleService;

    @Autowired
    private AvailabilityService availabilityService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @MockitoBean
    private ListingService listingService;

    @MockitoBean
    private ProviderVerificationFacade providerVerification;

    /** Real SlotService; single calls are slowed down to force a precise interleaving. */
    @MockitoSpyBean
    private SlotService slotService;

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(new Query(), Booking.class);
        mongoTemplate.remove(new Query(), BookingSeries.class);
        // Provider works every day 08:00–20:00 Colombo, 30 minutes buffer.
        List<WeeklyHoursRequest> week = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            week.add(new WeeklyHoursRequest(day, true, "08:00", "20:00"));
        }
        availabilityService.updateAvailability(PROVIDER, new UpdateAvailabilityRequest(week, 30));
        when(listingService.getListingPriceSnapshot(anyString(), anyList())).thenReturn(new PriceSnapshotResponse(
                "listing-1", PROVIDER, "cat-1", "Home Cleaning", PricingModel.FIXED, new BigDecimal("5000.00"), 60,
                new BigDecimal("0.10"), List.of(), new BigDecimal("5000.00"), 60, Instant.now()));
        when(providerVerification.isApprovedProvider(PROVIDER)).thenReturn(true);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // ---------- reschedule proposal vs another customer's booking request ----------

    @Test
    @DisplayName("F2: proposal checked the time first and is still saving → overlapping booking request waits and "
            + "is rejected; never both")
    void proposalFirstThenOverlappingBooking() throws Exception {
        Booking confirmed = confirmedBooking("customer-a1", at("09:00"));
        Instant proposed = at("14:00");
        CountDownLatch proposalChecked = slowAfterRescheduleCheck();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> proposal = executor.submit(() -> propose("customer-a1", confirmed.getId(), proposed));
            assertThat(proposalChecked.await(10, TimeUnit.SECONDS)).isTrue();
            // The proposal has passed its slot check and has not saved yet: book an overlapping time now.
            Future<String> booking = executor.submit(() -> book("customer-b1", at("14:30")));

            String proposalOutcome = proposal.get(60, TimeUnit.SECONDS);
            String bookingOutcome = booking.get(60, TimeUnit.SECONDS);
            log.info("F2 proposal-first: proposal={}, booking={}, held proposals={}, open bookings at 14:00-15:30={}",
                    proposalOutcome, bookingOutcome, heldProposals().size(), openBookingsOverlapping(proposed));

            assertThat(proposalOutcome).isEqualTo("PENDING");
            assertThat(bookingOutcome).isIn("SLOT_UNAVAILABLE", "BOOKING_BUSY");
            assertNoOverlap();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("F2: booking request checked the time first and is still saving → overlapping proposal waits and "
            + "is rejected; never both")
    void bookingFirstThenOverlappingProposal() throws Exception {
        Booking confirmed = confirmedBooking("customer-a2", at("09:00"));
        Instant proposed = at("15:00");
        CountDownLatch bookingChecked = slowAfterBookingCheck();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> booking = executor.submit(() -> book("customer-b2", at("15:00")));
            assertThat(bookingChecked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<String> proposal = executor.submit(() -> propose("customer-a2", confirmed.getId(), proposed));

            String bookingOutcome = booking.get(60, TimeUnit.SECONDS);
            String proposalOutcome = proposal.get(60, TimeUnit.SECONDS);
            log.info("F2 booking-first: booking={}, proposal={}, held proposals={}, open bookings at 15:00={}",
                    bookingOutcome, proposalOutcome, heldProposals().size(), openBookingsOverlapping(proposed));

            assertThat(bookingOutcome).isEqualTo("CREATED");
            assertThat(proposalOutcome).isIn("SLOT_UNAVAILABLE", "BOOKING_BUSY");
            assertNoOverlap();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("F2: proposals and booking requests for the same time at the same moment → exactly one wins")
    void simultaneousProposalsAndBookings() throws Exception {
        Instant target = at("16:00");
        List<Booking> confirmed = List.of(
                confirmedBooking("customer-p1", at("08:00")),
                confirmedBooking("customer-p2", at("10:00")),
                confirmedBooking("customer-p3", at("12:00")));
        int parallel = confirmed.size() + 3;
        ExecutorService executor = Executors.newFixedThreadPool(parallel);
        CountDownLatch ready = new CountDownLatch(parallel);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (Booking b : confirmed) {
                results.add(executor.submit(gated(ready, start,
                        () -> propose(b.getCustomerId(), b.getId(), target))));
            }
            for (int i = 0; i < 3; i++) {
                String customer = "customer-s" + i;
                results.add(executor.submit(gated(ready, start, () -> book(customer, target))));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get(60, TimeUnit.SECONDS));
            }
            log.info("F2 simultaneous: outcomes={}, held proposals={}, open bookings at 16:00={}", outcomes,
                    heldProposals().size(), openBookingsOverlapping(target));

            assertThat(outcomes).filteredOn(o -> o.equals("PENDING") || o.equals("CREATED")).hasSize(1);
            assertThat(outcomes).allMatch(o -> List.of("PENDING", "CREATED", "SLOT_UNAVAILABLE", "BOOKING_BUSY")
                    .contains(o));
            assertNoOverlap();
        } finally {
            executor.shutdownNow();
        }
    }

    // ---------- held time is released, original booking untouched ----------

    @Test
    @DisplayName("F2: rejected proposal releases its time; the original booking stays CONFIRMED at its old time")
    void rejectedProposalReleasesTime() {
        Booking confirmed = confirmedBooking("customer-r1", at("09:00"));
        Instant proposed = at("17:00");
        String requestId = proposeOk("customer-r1", confirmed.getId(), proposed);
        assertThat(book("customer-x1", proposed)).isEqualTo("SLOT_UNAVAILABLE");

        loginAs(PROVIDER, Role.PROVIDER);
        rescheduleService.reject(confirmed.getId(), requestId);

        assertReleased(confirmed, proposed, RescheduleStatus.REJECTED, "customer-x2");
    }

    @Test
    @DisplayName("F2: withdrawn proposal releases its time; the original booking stays CONFIRMED at its old time")
    void withdrawnProposalReleasesTime() {
        Booking confirmed = confirmedBooking("customer-w1", at("09:00"));
        Instant proposed = at("17:00");
        String requestId = proposeOk("customer-w1", confirmed.getId(), proposed);
        assertThat(book("customer-x3", proposed)).isEqualTo("SLOT_UNAVAILABLE");

        loginAs("customer-w1", Role.CUSTOMER);
        rescheduleService.withdraw(confirmed.getId(), requestId);

        assertReleased(confirmed, proposed, RescheduleStatus.WITHDRAWN, "customer-x4");
    }

    @Test
    @DisplayName("F2: expired proposal releases its time; the original booking stays CONFIRMED at its old time")
    void expiredProposalReleasesTime() {
        Booking confirmed = confirmedBooking("customer-e1", at("09:00"));
        Instant proposed = at("17:00");
        proposeOk("customer-e1", confirmed.getId(), proposed);
        assertThat(book("customer-x5", proposed)).isEqualTo("SLOT_UNAVAILABLE");

        // The answer deadline passes (status stays PENDING; the hold ends at expiresAt).
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(confirmed.getId())),
                new Update().set("rescheduleRequests.0.expiresAt", Instant.now().minusSeconds(60)), Booking.class);

        assertReleased(confirmed, proposed, RescheduleStatus.PENDING, "customer-x6");
    }

    // ---------- helpers ----------

    /** Slows the reschedule's own slot check down AFTER it ran, while its transaction still holds the guard. */
    private CountDownLatch slowAfterRescheduleCheck() {
        CountDownLatch checked = new CountDownLatch(1);
        AtomicBoolean once = new AtomicBoolean(false);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (once.compareAndSet(false, true)) {
                checked.countDown();
                Thread.sleep(HOLD_MILLIS);
            }
            return result;
        }).when(slotService).isSlotAvailable(anyString(), any(Instant.class), anyInt(), notNull());
        return checked;
    }

    /** Slows the booking request's slot check down AFTER it ran, while its transaction still holds the guard. */
    private CountDownLatch slowAfterBookingCheck() {
        CountDownLatch checked = new CountDownLatch(1);
        AtomicBoolean once = new AtomicBoolean(false);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (once.compareAndSet(false, true)) {
                checked.countDown();
                Thread.sleep(HOLD_MILLIS);
            }
            return result;
        }).when(slotService).isSlotAvailable(anyString(), any(Instant.class), anyInt());
        return checked;
    }

    private static Callable<String> gated(CountDownLatch ready, CountDownLatch start, Callable<String> action) {
        return () -> {
            ready.countDown();
            start.await();
            return action.call();
        };
    }

    private String propose(String customer, String bookingId, Instant newStart) {
        loginAs(customer, Role.CUSTOMER);
        try {
            RescheduleResponse response = rescheduleService.request(bookingId,
                    new RescheduleBookingRequest(newStart, "F2 test"));
            return response.reschedule().status().name();
        } catch (ApiException e) {
            return e.getErrorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String proposeOk(String customer, String bookingId, Instant newStart) {
        loginAs(customer, Role.CUSTOMER);
        try {
            return rescheduleService.request(bookingId, new RescheduleBookingRequest(newStart, "F2 test"))
                    .reschedule().id();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String book(String customer, Instant slotStart) {
        loginAs(customer, Role.CUSTOMER);
        try {
            bookingRequestService.createBookingRequest(new CreateBookingRequest(PROVIDER, "listing-1", slotStart,
                    List.of(), new BookingAddressRequest("12 Temple Road", null, "Nugegoda", "Colombo", "10250"),
                    null));
            return "CREATED";
        } catch (ApiException e) {
            return e.getErrorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void assertReleased(Booking original, Instant proposed, RescheduleStatus expectedStatus,
                                String nextCustomer) {
        String outcome = book(nextCustomer, proposed);
        Booking stored = mongoTemplate.findById(original.getId(), Booking.class);
        log.info("F2 release ({}): booking for the freed time={}, original status={} start={}", expectedStatus,
                outcome, stored.getStatus(), stored.getSlotStart());

        assertThat(outcome).isEqualTo("CREATED");
        assertThat(stored.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(stored.getSlotStart()).isEqualTo(original.getSlotStart());
        assertThat(stored.getSlotEnd()).isEqualTo(original.getSlotEnd());
        assertThat(stored.getRescheduleRequests()).hasSize(1);
        assertThat(stored.getRescheduleRequests().get(0).getStatus()).isEqualTo(expectedStatus);
        assertNoOverlap();
    }

    /** No held proposal overlaps an open booking or another held proposal of the provider (30-minute buffer). */
    private void assertNoOverlap() {
        List<Instant[]> busy = new ArrayList<>();
        for (Booking b : openBookings()) {
            busy.add(new Instant[] {b.getSlotStart(), b.getSlotEnd()});
        }
        List<Instant[]> held = heldProposals();
        for (int i = 0; i < held.size(); i++) {
            Instant[] proposal = held.get(i);
            for (Instant[] other : busy) {
                assertThat(overlaps(proposal, other)).as("held proposal overlaps an open booking").isFalse();
            }
            for (int j = i + 1; j < held.size(); j++) {
                assertThat(overlaps(proposal, held.get(j))).as("two held proposals overlap").isFalse();
            }
        }
    }

    private static boolean overlaps(Instant[] a, Instant[] b) {
        Duration buffer = Duration.ofMinutes(30);
        return a[0].isBefore(b[1].plus(buffer)) && a[1].isAfter(b[0].minus(buffer));
    }

    private List<Booking> openBookings() {
        return mongoTemplate.find(Query.query(Criteria.where("providerId").is(PROVIDER)
                .and("status").in(BookingStatus.OPEN_STATUSES)), Booking.class);
    }

    /** Proposed times of PENDING, unexpired reschedule requests. */
    private List<Instant[]> heldProposals() {
        Instant now = Instant.now();
        List<Instant[]> held = new ArrayList<>();
        for (Booking b : openBookings()) {
            for (RescheduleRequest r : b.getRescheduleRequests()) {
                if (r.getStatus() == RescheduleStatus.PENDING && r.getExpiresAt().isAfter(now)) {
                    held.add(new Instant[] {r.getProposedSlotStart(), r.getProposedSlotEnd()});
                }
            }
        }
        return held;
    }

    private long openBookingsOverlapping(Instant start) {
        Instant[] window = {start, start.plus(Duration.ofHours(1))};
        return openBookings().stream()
                .filter(b -> overlaps(window, new Instant[] {b.getSlotStart(), b.getSlotEnd()}))
                .count();
    }

    private Booking confirmedBooking(String customer, Instant start) {
        Instant now = Instant.now();
        Booking b = new Booking();
        b.setRef("BK-F2-" + UUID.randomUUID());
        b.setCustomerId(customer);
        b.setProviderId(PROVIDER);
        b.setListingId("listing-1");
        b.setSlotStart(start);
        b.setSlotEnd(start.plus(Duration.ofHours(1)));
        b.setDurationMinutes(60);
        b.setStatus(BookingStatus.CONFIRMED);
        b.setAddress(new BookingAddress("12 Temple Road", null, "Nugegoda", "Colombo", "10250"));
        b.setCreatedAt(now);
        b.setUpdatedAt(now);
        return mongoTemplate.insert(b);
    }

    /** {@code hh:mm} Colombo time, 7 days from today, as a UTC instant. */
    private static Instant at(String localTime) {
        LocalDate date = LocalDate.now(SlotServiceImpl.BUSINESS_ZONE).plusDays(7);
        return date.atTime(LocalTime.parse(localTime)).atZone(SlotServiceImpl.BUSINESS_ZONE).toInstant();
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
