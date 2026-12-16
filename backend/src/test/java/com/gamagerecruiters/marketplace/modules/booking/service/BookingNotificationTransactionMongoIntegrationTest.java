package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.bson.types.ObjectId;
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
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingAddress;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

/**
 * PR #116 review F1 (WP05-DEF-002): booking notifications with the real MongoDB transaction manager and the real
 * WP06 notification path (NotificationServiceImpl, user lookup, notification executor and repository).
 *
 * <p>The WP07 payment confirmation is reproduced exactly: {@code BookingFacade.markPaymentConfirmed()} as a trusted
 * PAYMENT_PROCESSING call inside the caller's MongoDB transaction. Nothing in the notification path is mocked.
 * Requires Docker. Skip with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class BookingNotificationTransactionMongoIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(BookingNotificationTransactionMongoIntegrationTest.class);
    private static final Duration WAIT = Duration.ofSeconds(15);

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
    private MongoTemplate mongoTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private MongoTransactionManager mongoTransactionManager;

    /** The real WP06 notification service bean. */
    @Autowired
    private NotificationService notificationService;

    private BookingFacadeImpl facade;
    private TransactionTemplate transactions;
    private String customerId;
    private String providerId;

    @BeforeEach
    void setUp() {
        // Like a WP07 webhook/background job: no logged-in user.
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        customerId = activeUser(Role.CUSTOMER);
        providerId = activeUser(Role.PROVIDER);
        facade = new BookingFacadeImpl(bookingRepository, new BookingPaymentPolicy(15, 15),
                new BookingNotifier(notificationService), Clock.systemUTC());
        transactions = new TransactionTemplate(mongoTransactionManager);
    }

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("F1 committed: payment confirmed inside a real MongoDB transaction → booking CONFIRMED and "
            + "BOOKING_CONFIRMED persisted for customer and provider")
    void committedTransactionPersistsBothNotifications() {
        Booking booking = awaitingPayment(customerId, providerId);

        transactions.executeWithoutResult(status -> confirmPayment(booking.getId()));

        assertThat(statusOf(booking)).isEqualTo(BookingStatus.CONFIRMED);
        List<Notification> saved = awaitNotifications(booking.getId(), 2);
        log.info("F1 committed: booking={} status={} notifications={}", booking.getRef(), statusOf(booking),
                saved.stream().map(n -> n.getType() + "->" + n.getUserId()).toList());
        assertThat(saved).extracting(Notification::getType).containsOnly(NotificationType.BOOKING_CONFIRMED);
        assertThat(saved).extracting(Notification::getUserId).containsExactlyInAnyOrder(customerId, providerId);
    }

    @Test
    @DisplayName("F1 rolled back: the caller's transaction fails after the payment was applied → booking unchanged "
            + "and no notification persisted")
    void rolledBackTransactionPersistsNothing() {
        Booking rolledBack = awaitingPayment(customerId, providerId);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            confirmPayment(rolledBack.getId());
            throw new IllegalStateException("simulated WP07 failure after the booking update");
        })).isInstanceOf(IllegalStateException.class);

        // Control booking confirmed afterwards: once its notifications are stored, anything queued earlier
        // for the rolled-back booking would have been stored too.
        Booking control = awaitingPayment(customerId, providerId);
        transactions.executeWithoutResult(status -> confirmPayment(control.getId()));
        awaitNotifications(control.getId(), 2);

        log.info("F1 rolled back: booking={} status={} notifications={}", rolledBack.getRef(), statusOf(rolledBack),
                notificationsFor(rolledBack.getId()).size());
        assertThat(statusOf(rolledBack)).isEqualTo(BookingStatus.AWAITING_PAYMENT);
        assertThat(notificationsFor(rolledBack.getId())).isEmpty();
    }

    @Test
    @DisplayName("F1 independent: notifications are written after the caller's transaction has finished, and a "
            + "failed notification never affects the committed booking")
    void notificationWritesDoNotDependOnCallerTransaction() {
        // Provider account does not exist: its notification fails inside WP06; the customer's still succeeds.
        String missingProvider = new ObjectId().toHexString();
        Booking booking = awaitingPayment(customerId, missingProvider);

        transactions.executeWithoutResult(status -> {
            confirmPayment(booking.getId());
            // Still inside the open transaction: nothing has been written to notifications yet.
            assertThat(notificationsFor(booking.getId())).isEmpty();
        });

        // The transaction (and its MongoDB session) is finished here; the notification still arrives.
        List<Notification> saved = awaitNotifications(booking.getId(), 1);
        log.info("F1 independent: booking={} status={} notifications={}", booking.getRef(), statusOf(booking),
                saved.stream().map(n -> n.getType() + "->" + n.getUserId()).toList());
        assertThat(statusOf(booking)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(saved).extracting(Notification::getUserId).containsExactly(customerId);
    }

    // ---------- helpers ----------

    private void confirmPayment(String bookingId) {
        TrustedBookingSystemCall.run(TrustedBookingSystemCall.Purpose.PAYMENT_PROCESSING,
                () -> facade.markPaymentConfirmed(bookingId, "pi_it_" + UUID.randomUUID()));
    }

    private String activeUser(Role role) {
        String id = new ObjectId().toHexString();
        User user = new User();
        user.setId(id);
        user.setName("F1 " + role.name().toLowerCase());
        user.setEmail("f1-" + id + "@wp05.test");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);
        return id;
    }

    private Booking awaitingPayment(String customer, String provider) {
        Instant now = Instant.now();
        Instant start = now.plus(Duration.ofDays(3));
        Booking b = new Booking();
        b.setRef("BK-F1-" + UUID.randomUUID());
        b.setCustomerId(customer);
        b.setProviderId(provider);
        b.setListingId("lst-f1");
        b.setSlotStart(start);
        b.setSlotEnd(start.plus(Duration.ofHours(1)));
        b.setDurationMinutes(60);
        b.setStatus(BookingStatus.AWAITING_PAYMENT);
        b.setAddress(new BookingAddress("12 Lake Rd", null, "Kandy", "Kandy", "20000"));
        b.setCreatedAt(now);
        b.setUpdatedAt(now);
        b.setPriceSnapshot(new BookingPriceSnapshot("Home Cleaning", "cat-1", "FIXED", new BigDecimal("5000.00"),
                List.of(), new BigDecimal("5000.00"), "LKR", new BigDecimal("0.10"), 60, now));
        return mongoTemplate.insert(b);
    }

    private BookingStatus statusOf(Booking booking) {
        return bookingRepository.findById(booking.getId()).orElseThrow().getStatus();
    }

    private List<Notification> notificationsFor(String bookingId) {
        return mongoTemplate.find(Query.query(Criteria.where("bookingId").is(bookingId)), Notification.class);
    }

    /** WP06 stores notifications on its own executor, so poll until they arrive. */
    private List<Notification> awaitNotifications(String bookingId, int expected) {
        Instant deadline = Instant.now().plus(WAIT);
        List<Notification> found = notificationsFor(bookingId);
        while (found.size() < expected && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            found = notificationsFor(bookingId);
        }
        assertThat(found).as("notifications for booking %s", bookingId).hasSize(expected);
        return found;
    }
}
