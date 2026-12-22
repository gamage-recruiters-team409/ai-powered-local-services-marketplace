package com.gamagerecruiters.marketplace.modules.payment.service;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationServiceImpl;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class FinancialNotificationTransactionMongoIntegrationTest {

    private static final Duration EXECUTOR_TIMEOUT = Duration.ofSeconds(15);
    private static final String RECIPIENT = "wp07-it-recipient";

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
    private FinancialNotificationService financialNotifications;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    @Qualifier("notificationExecutor")
    private Executor notificationExecutor;

    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(mongoTransactionManager);

        assertThat(notificationService).isInstanceOf(NotificationServiceImpl.class);

        User user = new User();
        user.setId(RECIPIENT);
        user.setName("WP07 integration recipient");
        user.setEmail("wp07-integration-recipient@example.test");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setCreatedAt(Instant.now());
        mongoTemplate.save(user);
    }

    @Test
    @DisplayName("A committed financial transaction persists exactly one notification")
    void committedTransactionPersistsExpectedNotificationExactlyOnce() throws InterruptedException {
        String bookingId = UUID.randomUUID().toString();

        transactions.executeWithoutResult(status ->
                financialNotifications.send("PAYMENT_SUCCESSFUL", RECIPIENT, bookingId));

        awaitNotificationWrites();

        List<Notification> saved = notificationsFor(bookingId);
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getType()).isEqualTo(NotificationType.PAYMENT_SUCCESSFUL);
        assertThat(saved.get(0).getUserId()).isEqualTo(RECIPIENT);
        assertThat(saved.get(0).getBookingId()).isEqualTo(bookingId);
    }

    @Test
    @DisplayName("A rolled-back financial transaction persists no notification")
    void rolledBackTransactionPersistsNoNotification() throws InterruptedException {
        String rolledBackBookingId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            financialNotifications.send("PAYMENT_SUCCESSFUL", RECIPIENT, rolledBackBookingId);
            throw new IllegalStateException("simulated financial transaction failure");
        })).isInstanceOf(IllegalStateException.class);

        String committedControlBookingId = UUID.randomUUID().toString();
        transactions.executeWithoutResult(status ->
                financialNotifications.send("PAYMENT_SUCCESSFUL", RECIPIENT, committedControlBookingId));
        awaitNotificationWrites();

        assertThat(notificationsFor(rolledBackBookingId)).isEmpty();
        List<Notification> controlNotifications = notificationsFor(committedControlBookingId);
        assertThat(controlNotifications).hasSize(1);
        assertThat(controlNotifications.get(0).getType()).isEqualTo(NotificationType.PAYMENT_SUCCESSFUL);
        assertThat(controlNotifications.get(0).getUserId()).isEqualTo(RECIPIENT);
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
