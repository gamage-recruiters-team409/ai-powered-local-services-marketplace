package com.gamagerecruiters.marketplace.modules.booking.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleRequest;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.initializer.BookingIndexInitializer;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotServiceImpl;

/**
 * Runs the booking foundation against a real MongoDB (Testcontainers):
 * index creation on a fresh database, BookingFacade queries and status changes on real data,
 * unique booking reference, optimistic locking and simultaneous status changes.
 * Requires Docker. Skip explicitly with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class BookingMongoIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(BookingMongoIntegrationTest.class);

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
    private BookingFacade bookingFacade;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingIndexInitializer indexInitializer;

    @Autowired
    private MongoTemplate mongoTemplate;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @BeforeEach
    void cleanData() {
        // Remove documents only; indexes stay in place.
        mongoTemplate.remove(new Query(), Booking.class);
    }

    private Booking booking(String customerId, BookingStatus status) {
        Booking booking = new Booking();
        booking.setRef("BK-TEST-" + UUID.randomUUID());
        booking.setCustomerId(customerId);
        booking.setProviderId("provider-1");
        booking.setListingId("listing-1");
        booking.setSlotStart(Instant.parse("2026-12-01T04:30:00Z"));
        booking.setSlotEnd(Instant.parse("2026-12-01T06:30:00Z"));
        booking.setStatus(status);
        booking.setCreatedAt(Instant.now());
        booking.setUpdatedAt(Instant.now());
        return booking;
    }

    private static RescheduleRequest reschedule(RescheduleStatus status, String proposedStart, String proposedEnd,
                                                Instant expiresAt) {
        RescheduleRequest request = new RescheduleRequest();
        request.setId(UUID.randomUUID().toString());
        request.setStatus(status);
        request.setProposedSlotStart(Instant.parse(proposedStart));
        request.setProposedSlotEnd(Instant.parse(proposedEnd));
        request.setRequestedAt(Instant.now());
        request.setExpiresAt(expiresAt);
        return request;
    }

    @Test
    @DisplayName("Real MongoDB (WP05-DEF-004): only PENDING, unexpired proposals overlapping the range are held")
    void pendingRescheduleQueryOnRealData() {
        Instant now = Instant.now();
        Instant future = now.plus(Duration.ofHours(6));
        Instant past = now.minus(Duration.ofMinutes(1));
        // Proposals on 2026-12-02 10:00-12:00 Colombo (04:30-06:30Z) unless stated otherwise.
        Booking held = booking("customer-1", BookingStatus.CONFIRMED);
        held.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.PENDING, "2026-12-02T04:30:00Z", "2026-12-02T06:30:00Z", future))));
        Booking expired = booking("customer-2", BookingStatus.CONFIRMED);
        expired.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.PENDING, "2026-12-02T04:30:00Z", "2026-12-02T06:30:00Z", past))));
        Booking rejected = booking("customer-3", BookingStatus.CONFIRMED);
        rejected.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.REJECTED, "2026-12-02T04:30:00Z", "2026-12-02T06:30:00Z", future))));
        Booking otherDay = booking("customer-4", BookingStatus.CONFIRMED);
        otherDay.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.PENDING, "2026-12-05T04:30:00Z", "2026-12-05T06:30:00Z", future))));
        Booking cancelled = booking("customer-5", BookingStatus.CANCELLED_BY_CUSTOMER);
        cancelled.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.PENDING, "2026-12-02T04:30:00Z", "2026-12-02T06:30:00Z", future))));
        Booking otherProvider = booking("customer-6", BookingStatus.CONFIRMED);
        otherProvider.setProviderId("provider-2");
        otherProvider.setRescheduleRequests(new ArrayList<>(List.of(
                reschedule(RescheduleStatus.PENDING, "2026-12-02T04:30:00Z", "2026-12-02T06:30:00Z", future))));
        bookingRepository.saveAll(List.of(held, expired, rejected, otherDay, cancelled, otherProvider));

        // 2026-12-02 working day 08:00-17:00 Colombo = 02:30-11:30Z
        List<Booking> found = bookingRepository.findWithPendingRescheduleInRange(List.of("provider-1"),
                SlotServiceImpl.TIME_BLOCKING_STATUSES, Instant.parse("2026-12-02T11:30:00Z"),
                Instant.parse("2026-12-02T02:30:00Z"), now);

        assertThat(found).extracting(Booking::getCustomerId).containsExactly("customer-1");
    }

    @Test
    @DisplayName("Real MongoDB, fresh database: bookings collection and its 3 indexes are created from nothing")
    void freshDatabaseCreatesCollectionAndIndexes() {
        mongoTemplate.dropCollection(Booking.class);
        assertThat(mongoTemplate.collectionExists("bookings")).isFalse();

        indexInitializer.initializeIndexes();

        assertThat(mongoTemplate.collectionExists("bookings")).isTrue();

        Document ref = findIndex("ref_1");
        Document providerSlot = findIndex("providerId_1_slotStart_1");
        Document customerStatus = findIndex("customerId_1_status_1");
        log.info("Fresh database - bookings index created: {}", ref.toJson());
        log.info("Fresh database - bookings index created: {}", providerSlot.toJson());
        log.info("Fresh database - bookings index created: {}", customerStatus.toJson());

        assertThat(new ArrayList<>(ref.get("key", Document.class).keySet())).containsExactly("ref");
        assertThat(ref.getBoolean("unique")).isTrue();
        assertThat(ref.getBoolean("sparse", false)).isFalse();
        assertThat(ref.containsKey("partialFilterExpression")).isFalse();
        assertThat(new ArrayList<>(providerSlot.get("key", Document.class).keySet()))
                .containsExactly("providerId", "slotStart");
        assertThat(providerSlot.getBoolean("unique", false)).isFalse();
        assertThat(new ArrayList<>(customerStatus.get("key", Document.class).keySet()))
                .containsExactly("customerId", "status");
        assertThat(customerStatus.getBoolean("unique", false)).isFalse();
    }

    @Test
    @DisplayName("Real MongoDB: hasOpenBookingsForCustomer is true for each open status and false for closed ones")
    void hasOpenBookingsForCustomerOnRealData() {
        for (BookingStatus status : BookingStatus.values()) {
            mongoTemplate.remove(new Query(), Booking.class);
            bookingRepository.save(booking("customer-1", status));

            boolean open = bookingFacade.hasOpenBookingsForCustomer("customer-1");
            log.info("hasOpenBookingsForCustomer with status {} -> {}", status, open);

            assertThat(open).as("status %s", status).isEqualTo(BookingStatus.OPEN_STATUSES.contains(status));
        }

        assertThat(bookingFacade.hasOpenBookingsForCustomer("customer-without-bookings")).isFalse();
    }

    @Test
    @DisplayName("Real MongoDB: getBookingParticipants returns the stored IDs and status")
    void getBookingParticipantsOnRealData() {
        Booking saved = bookingRepository.save(booking("customer-2", BookingStatus.CONFIRMED));

        BookingParticipants participants = bookingFacade.getBookingParticipants(saved.getId());

        assertThat(participants).isEqualTo(new BookingParticipants(
                saved.getId(), null, "listing-1", "customer-2", "provider-1", BookingStatus.CONFIRMED,
                Instant.parse("2026-12-01T04:30:00Z"), Instant.parse("2026-12-01T06:30:00Z")));
    }

    @Test
    @DisplayName("Real MongoDB: duplicate booking reference is rejected by the unique index")
    void duplicateRefIsRejected() {
        Booking first = booking("customer-3", BookingStatus.PENDING_PROVIDER);
        first.setRef("BK-DUPLICATE-1");
        bookingRepository.save(first);

        Booking second = booking("customer-4", BookingStatus.PENDING_PROVIDER);
        second.setRef("BK-DUPLICATE-1");

        assertThatThrownBy(() -> bookingRepository.save(second)).isInstanceOf(DuplicateKeyException.class);
        log.info("Duplicate booking reference BK-DUPLICATE-1 rejected by unique index ref_1");
    }

    @Test
    @DisplayName("Real MongoDB: optimistic locking stops a stale copy from overwriting a newer status change")
    void optimisticLockingRejectsStaleUpdate() {
        Booking saved = bookingRepository.save(booking("customer-5", BookingStatus.PENDING_PROVIDER));

        Booking copyA = bookingRepository.findById(saved.getId()).orElseThrow();
        Booking copyB = bookingRepository.findById(saved.getId()).orElseThrow();

        copyA.changeStatus(BookingStatus.AWAITING_PAYMENT, "provider-1", null, Instant.now());
        bookingRepository.save(copyA);

        copyB.changeStatus(BookingStatus.DECLINED, "provider-1", "Not available", Instant.now());
        assertThatThrownBy(() -> bookingRepository.save(copyB))
                .isInstanceOf(OptimisticLockingFailureException.class);

        Booking stored = bookingRepository.findById(saved.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(BookingStatus.AWAITING_PAYMENT);
        assertThat(stored.getTimeline()).hasSize(1);
    }

    @Test
    @DisplayName("Real MongoDB: provider starts and marks completion (authenticated), internal job auto-confirms after 48 h as SYSTEM")
    void completionFlowIsStoredWithTimeline() throws Exception {
        Booking saved = bookingRepository.save(booking("customer-6", BookingStatus.CONFIRMED));

        loginAs("provider-1", Role.PROVIDER);
        bookingFacade.markInProgress(saved.getId(), "provider-1");
        bookingFacade.markCompletionPending(saved.getId(), "provider-1");
        SecurityContextHolder.clearContext();

        // Simulate that 49 hours have passed since the provider marked completion.
        Booking pending = bookingRepository.findById(saved.getId()).orElseThrow();
        pending.getTimeline().get(pending.getTimeline().size() - 1)
                .setChangedAt(Instant.now().minus(Duration.ofHours(49)));
        bookingRepository.save(pending);

        // Run like a scheduled job: separate thread, no HTTP request, no logged-in user.
        ExecutorService scheduler = Executors.newSingleThreadExecutor();
        BookingParticipants result;
        try {
            result = scheduler.submit(() -> bookingFacade.markCompletedBySystem(saved.getId()))
                    .get(30, TimeUnit.SECONDS);
        } finally {
            scheduler.shutdownNow();
        }

        Booking stored = bookingRepository.findById(saved.getId()).orElseThrow();
        log.info("Completion flow stored: status={}, timeline={}", stored.getStatus(),
                stored.getTimeline().stream().map(c -> c.getFromStatus() + "->" + c.getToStatus()
                        + " by " + c.getChangedBy()).toList());

        assertThat(result.status()).isEqualTo(BookingStatus.COMPLETED);
        assertThat(stored.getStatus()).isEqualTo(BookingStatus.COMPLETED);
        assertThat(stored.getTimeline()).extracting(BookingStatusChange::getToStatus).containsExactly(
                BookingStatus.IN_PROGRESS, BookingStatus.COMPLETION_PENDING, BookingStatus.COMPLETED);
        assertThat(stored.getTimeline()).extracting(BookingStatusChange::getChangedBy).containsExactly(
                "provider-1", "provider-1", "SYSTEM");
    }

    @Test
    @DisplayName("Real MongoDB: 10 simultaneous markInProgress calls -> exactly one succeeds, others get 409, one timeline entry")
    void simultaneousStatusChangesApplyOnce() throws Exception {
        Booking saved = bookingRepository.save(booking("customer-7", BookingStatus.CONFIRMED));
        int parallel = 10;
        ExecutorService executor = Executors.newFixedThreadPool(parallel);
        CountDownLatch ready = new CountDownLatch(parallel);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();

        try {
            for (int i = 0; i < parallel; i++) {
                results.add(executor.submit(() -> {
                    loginAs("provider-1", Role.PROVIDER);
                    ready.countDown();
                    start.await();
                    try {
                        bookingFacade.markInProgress(saved.getId(), "provider-1");
                        return "OK";
                    } catch (ResourceConflictException e) {
                        return e.getErrorCode();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get(30, TimeUnit.SECONDS));
            }

            Booking stored = bookingRepository.findById(saved.getId()).orElseThrow();
            log.info("Simultaneous markInProgress: requests={}, succeeded={}, conflicts={}, timeline entries={}",
                    parallel, outcomes.stream().filter("OK"::equals).count(),
                    outcomes.stream().filter(o -> !"OK".equals(o)).count(), stored.getTimeline().size());

            assertThat(outcomes).filteredOn("OK"::equals).hasSize(1);
            assertThat(outcomes).filteredOn(o -> !"OK".equals(o))
                    .allMatch(o -> o.equals("BOOKING_UPDATE_CONFLICT") || o.equals("INVALID_STATUS_TRANSITION"));
            assertThat(stored.getStatus()).isEqualTo(BookingStatus.IN_PROGRESS);
            assertThat(stored.getTimeline()).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("Real MongoDB: slot conflict query returns only time-holding bookings of this provider that overlap the window")
    void slotConflictQueryOnRealData() {
        Instant from = Instant.parse("2026-12-01T03:30:00Z");
        Instant to = Instant.parse("2026-12-01T11:30:00Z");

        Booking overlappingConfirmed = booking("customer-8", BookingStatus.CONFIRMED);   // 04:30–06:30 UTC
        Booking overlappingDeclined = booking("customer-9", BookingStatus.DECLINED);
        Booking otherDay = booking("customer-10", BookingStatus.CONFIRMED);
        otherDay.setSlotStart(Instant.parse("2026-12-02T04:30:00Z"));
        otherDay.setSlotEnd(Instant.parse("2026-12-02T06:30:00Z"));
        Booking otherProvider = booking("customer-11", BookingStatus.PENDING_PROVIDER);
        otherProvider.setProviderId("provider-2");
        bookingRepository.saveAll(List.of(overlappingConfirmed, overlappingDeclined, otherDay, otherProvider));

        List<Booking> found = bookingRepository.findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                "provider-1", SlotServiceImpl.TIME_BLOCKING_STATUSES, to, from);

        log.info("Slot conflict query: found={} (expected only the overlapping CONFIRMED booking of provider-1)",
                found.stream().map(b -> b.getCustomerId() + ":" + b.getStatus()).toList());

        assertThat(found).extracting(Booking::getCustomerId).containsExactly("customer-8");
    }

    @Test
    @DisplayName("Real MongoDB: COMPLETION_PENDING and DISPUTED bookings still block their time; resolved bookings do not")
    void unresolvedStatusesStillBlockTimeOnRealData() {
        Instant from = Instant.parse("2026-12-01T03:30:00Z");
        Instant to = Instant.parse("2026-12-01T11:30:00Z");

        Booking completionPending = booking("customer-12", BookingStatus.COMPLETION_PENDING);
        Booking disputed = booking("customer-13", BookingStatus.DISPUTED);
        Booking completed = booking("customer-14", BookingStatus.COMPLETED);
        Booking cancelled = booking("customer-15", BookingStatus.CANCELLED_BY_CUSTOMER);
        bookingRepository.saveAll(List.of(completionPending, disputed, completed, cancelled));

        List<Booking> found = bookingRepository.findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                "provider-1", SlotServiceImpl.TIME_BLOCKING_STATUSES, to, from);

        log.info("Unresolved status conflict query: found={} (expected COMPLETION_PENDING and DISPUTED only)",
                found.stream().map(b -> b.getCustomerId() + ":" + b.getStatus()).toList());

        assertThat(found).extracting(Booking::getStatus)
                .containsExactlyInAnyOrder(BookingStatus.COMPLETION_PENDING, BookingStatus.DISPUTED);
    }

    @Test
    @DisplayName("Real MongoDB: an old booking whose price snapshot has no duration fields is still readable (0)")
    void oldPriceSnapshotWithoutDurationIsReadable() {
        Document addOn = new Document("addOnId", "addon-1").append("title", "Extra room")
                .append("extraPrice", "500");
        Document price = new Document("serviceTitle", "Electric System")
                .append("totalPrice", "2500")
                .append("currency", "LKR")
                .append("addOns", List.of(addOn));
        Document old = new Document("ref", "BK-OLD-1").append("customerId", "customer-old")
                .append("providerId", "provider-1").append("listingId", "listing-1")
                .append("status", BookingStatus.CONFIRMED.name())
                .append("slotStart", Date.from(Instant.parse("2026-12-01T04:30:00Z")))
                .append("slotEnd", Date.from(Instant.parse("2026-12-01T06:30:00Z")))
                .append("priceSnapshot", price);
        mongoTemplate.getCollection("bookings").insertOne(old);

        // Read through the normal mapping: before the fix this threw MappingInstantiationException.
        Booking read = mongoTemplate.findOne(Query.query(Criteria.where("ref").is("BK-OLD-1")), Booking.class);

        assertThat(read).isNotNull();
        assertThat(read.getPriceSnapshot().serviceTitle()).isEqualTo("Electric System");
        assertThat(read.getPriceSnapshot().totalPrice()).isEqualByComparingTo("2500");
        assertThat(read.getPriceSnapshot().durationMinutes()).isZero();
        assertThat(read.getPriceSnapshot().addOns()).singleElement()
                .satisfies(a -> assertThat(a.extraDurationMinutes()).isZero());
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private Document findIndex(String indexName) {
        for (Document index : mongoTemplate.getCollection("bookings").listIndexes()) {
            if (indexName.equals(index.getString("name"))) {
                return index;
            }
        }
        throw new AssertionError("Index " + indexName + " not found on bookings");
    }
}
