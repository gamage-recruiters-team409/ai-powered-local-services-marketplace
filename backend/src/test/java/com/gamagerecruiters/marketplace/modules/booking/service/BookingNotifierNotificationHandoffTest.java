package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingAddress;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingDeclineReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.EmailSender;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationDataSanitizer;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationServiceImpl;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationTextBuilder;

/**
 * WP05-DEF-002 regression: the WP05 → WP06 notification hand-over inside a real Spring transaction.
 *
 * <p>Uses the real {@link BookingNotifier} and the real WP06 {@link NotificationServiceImpl} (only the repository,
 * user lookup and e-mail are mocked). The transaction is driven by a real {@link TransactionTemplate}, the same way
 * WP07 calls {@code BookingFacade.markPaymentConfirmed()} and WP05 declines pending requests when blocking a date.
 * Mocking {@code NotificationService} (as BookingNotifierTest does) cannot show this defect, because the loss only
 * happens when both modules defer their work to the end of the same transaction.
 */
class BookingNotifierNotificationHandoffTest {

    private static final Instant SLOT = Instant.parse("2026-12-20T04:30:00Z");

    private final UserInternalService users = mock(UserInternalService.class);
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final TransactionTemplate transaction = new TransactionTemplate(new NoOpTransactionManager());
    private BookingNotifier notifier;

    @BeforeEach
    void setUp() {
        active("cust-1");
        active("prov-1");
        NotificationServiceImpl notifications = new NotificationServiceImpl(users, repository,
                new NotificationDataSanitizer(), Runnable::run, task -> { }, mock(EmailSender.class),
                new NotificationTextBuilder(), mock(MongoTemplate.class));
        notifier = new BookingNotifier(notifications);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("Payment confirmed inside the caller's transaction (WP07): BOOKING_CONFIRMED is saved for both parties after commit")
    void paymentConfirmedInsideTransactionIsSavedForBothParties() {
        transaction.executeWithoutResult(status -> {
            notifier.confirmed(booking(BookingStatus.CONFIRMED));
            verify(repository, never()).save(any(Notification.class));
        });

        List<Notification> saved = saved(2);
        assertThat(saved).extracting(Notification::getType)
                .containsOnly(NotificationType.BOOKING_CONFIRMED);
        assertThat(saved).extracting(Notification::getUserId)
                .containsExactlyInAnyOrder("cust-1", "prov-1");
        assertThat(saved).extracting(Notification::getBookingId).containsOnly("b-1");
    }

    @Test
    @DisplayName("Block date inside WP05's own transaction: the customer's BOOKING_DECLINED is saved after commit")
    void declineInsideTransactionIsSaved() {
        transaction.executeWithoutResult(status ->
                notifier.declined(booking(BookingStatus.DECLINED), BookingDeclineReason.NOT_AVAILABLE));

        Notification saved = saved(1).get(0);
        assertThat(saved.getType()).isEqualTo(NotificationType.BOOKING_DECLINED);
        assertThat(saved.getUserId()).isEqualTo("cust-1");
    }

    @Test
    @DisplayName("Rolled-back transaction: nothing is saved")
    void rolledBackTransactionSavesNothing() {
        transaction.executeWithoutResult(status -> {
            notifier.confirmed(booking(BookingStatus.CONFIRMED));
            status.setRollbackOnly();
        });

        verify(repository, never()).save(any(Notification.class));
    }

    @Test
    @DisplayName("No transaction open: both notifications are saved immediately")
    void withoutTransactionSavesImmediately() {
        notifier.confirmed(booking(BookingStatus.CONFIRMED));

        assertThat(saved(2)).extracting(Notification::getType)
                .containsOnly(NotificationType.BOOKING_CONFIRMED);
    }

    private List<Notification> saved(int count) {
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(repository, times(count)).save(captor.capture());
        return captor.getAllValues();
    }

    private void active(String userId) {
        when(users.getContactById(userId))
                .thenReturn(new UserInternalService.UserContact(userId, "Test User", userId + "@example.test",
                        UserStatus.ACTIVE));
    }

    private static Booking booking(BookingStatus status) {
        Booking b = new Booking();
        b.setId("b-1");
        b.setRef("BK-20261220-QA0002");
        b.setCustomerId("cust-1");
        b.setProviderId("prov-1");
        b.setSlotStart(SLOT);
        b.setStatus(status);
        b.setAddress(new BookingAddress("12 Lake Rd", null, "Kandy", "Kandy", "20000"));
        return b;
    }

    /** A real Spring transaction lifecycle (begin, commit/rollback, synchronization) without a database. */
    private static final class NoOpTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
