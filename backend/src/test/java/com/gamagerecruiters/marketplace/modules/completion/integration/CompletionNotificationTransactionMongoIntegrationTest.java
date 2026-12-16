package com.gamagerecruiters.marketplace.modules.completion.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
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
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatusChange;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.dto.MarkCompletedRequest;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.completion.service.ServiceCompletionService;
import com.gamagerecruiters.marketplace.modules.completion.service.ServiceCompletionServiceImpl;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationServiceImpl;

@SpringBootTest(properties = {
        "app.completion.auto-confirm.enabled=false",
        "app.completion.dispute-link.enabled=false",
        "app.completion.reminders.enabled=false"
})
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class CompletionNotificationTransactionMongoIntegrationTest {

    private static final Duration EXECUTOR_TIMEOUT = Duration.ofSeconds(15);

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
    private MongoTransactionManager mongoTransactionManager;

    @Autowired
    private ServiceCompletionService completionService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    @Qualifier("notificationExecutor")
    private Executor notificationExecutor;

    private TransactionTemplate transactions;
    private String customerId;
    private String providerId;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(mongoTransactionManager);
        assertThat(completionService).isInstanceOf(ServiceCompletionServiceImpl.class);
        assertThat(notificationService).isInstanceOf(NotificationServiceImpl.class);

        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        customerId = activeUser(Role.CUSTOMER);
        providerId = activeUser(Role.PROVIDER);
    }

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("A committed completion transaction persists exactly one notification")
    void committedCompletionPersistsExpectedNotificationExactlyOnce() throws InterruptedException {
        Booking booking = saveStartedBooking();
        signIn(providerId, Role.PROVIDER);

        completionService.markCompleted(booking.getId(), providerId,
                new MarkCompletedRequest("Service completed", List.of()));

        awaitNotificationWrites();

        List<Notification> saved = notificationsFor(booking.getId());
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getType())
                .isEqualTo(NotificationType.SERVICE_COMPLETED_AWAITING_CONFIRMATION);
        assertThat(saved.get(0).getUserId()).isEqualTo(customerId);
        assertThat(saved.get(0).getBookingId()).isEqualTo(booking.getId());
        assertThat(saved.get(0).getData()).containsEntry("bookingStatus", BookingStatus.COMPLETION_PENDING.name());
    }

    @Test
    @DisplayName("A rolled-back completion transaction persists no notification")
    void rolledBackCompletionPersistsNoNotification() throws InterruptedException {
        Booking rolledBack = saveStartedBooking();
        signIn(providerId, Role.PROVIDER);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            completionService.markCompleted(rolledBack.getId(), providerId,
                    new MarkCompletedRequest("Service completed", List.of()));
            throw new IllegalStateException("simulated failure after completion notification registration");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(booking(rolledBack.getId()).getStatus()).isEqualTo(BookingStatus.IN_PROGRESS);
        assertThat(completion(rolledBack.getId()).getMarkedCompletedAt()).isNull();

        Booking committedControl = saveStartedBooking();
        completionService.markCompleted(committedControl.getId(), providerId,
                new MarkCompletedRequest("Service completed", List.of()));
        awaitNotificationWrites();

        assertThat(notificationsFor(rolledBack.getId())).isEmpty();
        List<Notification> controlNotifications = notificationsFor(committedControl.getId());
        assertThat(controlNotifications).hasSize(1);
        assertThat(controlNotifications.get(0).getType())
                .isEqualTo(NotificationType.SERVICE_COMPLETED_AWAITING_CONFIRMATION);
        assertThat(controlNotifications.get(0).getUserId()).isEqualTo(customerId);
    }

    private String activeUser(Role role) {
        String id = new ObjectId().toHexString();
        User user = new User();
        user.setId(id);
        user.setName("WP08 integration " + role.name().toLowerCase());
        user.setEmail("wp08-" + id + "@example.test");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.now());
        mongoTemplate.insert(user);
        return id;
    }

    private Booking saveStartedBooking() {
        Instant now = Instant.now();
        Booking booking = new Booking();
        booking.setId(new ObjectId().toHexString());
        booking.setRef("BK-WP08-" + UUID.randomUUID());
        booking.setCustomerId(customerId);
        booking.setProviderId(providerId);
        booking.setListingId("wp08-integration-listing");
        booking.setSlotStart(now.minus(Duration.ofHours(3)));
        booking.setSlotEnd(now.minus(Duration.ofHours(1)));
        booking.setStatus(BookingStatus.IN_PROGRESS);
        booking.setCreatedAt(now.minus(Duration.ofDays(3)));
        booking.setUpdatedAt(now.minus(Duration.ofDays(3)));
        booking.getTimeline().add(new BookingStatusChange(
                BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS, now.minus(Duration.ofHours(2)), providerId, null));
        booking = mongoTemplate.insert(booking);

        ServiceCompletion completion = new ServiceCompletion();
        completion.setBookingId(booking.getId());
        completion.setCustomerId(customerId);
        completion.setProviderId(providerId);
        completion.setStartedAt(now.minus(Duration.ofHours(2)));
        completion.setCreatedAt(now.minus(Duration.ofHours(2)));
        completion.setUpdatedAt(now.minus(Duration.ofHours(2)));
        mongoTemplate.insert(completion);
        return booking;
    }

    private void signIn(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@example.com", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private Booking booking(String bookingId) {
        return mongoTemplate.findById(bookingId, Booking.class);
    }

    private ServiceCompletion completion(String bookingId) {
        return mongoTemplate.findOne(
                Query.query(Criteria.where("bookingId").is(bookingId)),
                ServiceCompletion.class);
    }

    private List<Notification> notificationsFor(String bookingId) {
        return mongoTemplate.find(
                Query.query(Criteria.where("bookingId").is(bookingId)),
                Notification.class);
    }

    private void awaitNotificationWrites() throws InterruptedException {
        CountDownLatch executorBarrier = new CountDownLatch(1);
        notificationExecutor.execute(executorBarrier::countDown);
        assertThat(executorBarrier.await(EXECUTOR_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                .as("notification executor finishes previously queued saves")
                .isTrue();
    }
}
