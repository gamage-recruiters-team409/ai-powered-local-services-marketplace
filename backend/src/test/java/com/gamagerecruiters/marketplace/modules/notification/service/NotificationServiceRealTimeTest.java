package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.messaging.service.RealTimeDeliveryService;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationResponse;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;

class NotificationServiceRealTimeTest {

    private UserInternalService users;
    private NotificationRepository repository;
    private EmailSender emailSender;
    private MongoTemplate mongoTemplate;
    private NotificationPreferenceService preferenceService;
    private RealTimeDeliveryService realTimeDeliveryService;
    private NotificationServiceImpl service;

    @BeforeEach
    void setUp() {
        users = mock(UserInternalService.class);
        repository = mock(NotificationRepository.class);
        emailSender = mock(EmailSender.class);
        mongoTemplate = mock(MongoTemplate.class);
        preferenceService = mock(NotificationPreferenceService.class);
        realTimeDeliveryService = mock(RealTimeDeliveryService.class);

        service = new NotificationServiceImpl(
                users,
                repository,
                new NotificationDataSanitizer(),
                Runnable::run,
                Runnable::run,
                emailSender,
                new NotificationTextBuilder(),
                mongoTemplate,
                preferenceService,
                realTimeDeliveryService
        );

        when(users.getContactById("user-1"))
                .thenReturn(new UserInternalService.UserContact("user-1", "User", "u@test.local", UserStatus.ACTIVE));
        when(repository.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId("notif-1");
            return n;
        });
        when(mongoTemplate.insert(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId("notif-1");
            return n;
        });
        when(preferenceService.isEmailEnabled(any(), any())).thenReturn(true);
        when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("ok"));
    }

    @AfterEach
    void cleanTransactions() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void notifyPushesPostCommitAndNeverOnRollback() {
        TransactionSynchronizationManager.initSynchronization();
        service.notify(new NotificationEvent(NotificationType.BOOKING_ACCEPTED, "user-1", "booking-1", Map.of()));
        verifyNoInteractions(realTimeDeliveryService);

        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);

        ArgumentCaptor<NotificationResponse> captor = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(realTimeDeliveryService).pushNotification(eq("user-1"), captor.capture());
        assertEquals("notif-1", captor.getValue().id());
        assertEquals(NotificationType.BOOKING_ACCEPTED, captor.getValue().type());
        assertEquals("Booking accepted", captor.getValue().title());
        assertEquals("booking-1", captor.getValue().bookingId());
        TransactionSynchronizationManager.clearSynchronization();

        TransactionSynchronizationManager.initSynchronization();
        service.notify(new NotificationEvent(NotificationType.BOOKING_ACCEPTED, "user-1", "booking-2", Map.of()));
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        TransactionSynchronizationManager.clearSynchronization();
        verify(realTimeDeliveryService).pushNotification(eq("user-1"), any());
    }

    @Test
    void notifySkipsPushWhenDuplicateNewMessageOrSaveFails() {
        when(mongoTemplate.exists(any(), eq(Notification.class))).thenReturn(true);
        service.notify(new NotificationEvent(NotificationType.NEW_MESSAGE, "user-1", "b-1", Map.of("conversationId", "c-1")));
        verifyNoInteractions(realTimeDeliveryService);

        when(mongoTemplate.exists(any(), eq(Notification.class))).thenReturn(false);
        doThrow(new RuntimeException("save failed")).when(repository).save(any());
        service.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED, "user-1", "b-1", Map.of()));
        verifyNoInteractions(realTimeDeliveryService);
    }

    @Test
    void deliverOncePushesOnDeliveredAndSkipsAlreadyDeliveredInactiveAndFailed() {
        NotificationDelivery delivered = service.deliverOnce(
                new NotificationEvent(NotificationType.COMPLETION_CONFIRM_REMINDER, "user-1", "b-1", Map.of()),
                "key-1"
        );
        assertEquals(NotificationDelivery.DELIVERED, delivered);
        verify(realTimeDeliveryService).pushNotification(eq("user-1"), any(NotificationResponse.class));

        when(mongoTemplate.insert(any(Notification.class))).thenThrow(new DuplicateKeyException("dup"));
        assertEquals(
                NotificationDelivery.ALREADY_DELIVERED,
                service.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION, "user-1", "b-1", Map.of()), "key-2")
        );

        when(users.getContactById("inactive"))
                .thenReturn(new UserInternalService.UserContact("inactive", "N", "e", UserStatus.SUSPENDED));
        assertEquals(
                NotificationDelivery.RECIPIENT_INACTIVE,
                service.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION, "inactive", "b-1", Map.of()), "key-3")
        );

        when(mongoTemplate.insert(any(Notification.class))).thenThrow(new DataAccessResourceFailureException("db down"));
        assertEquals(
                NotificationDelivery.FAILED,
                service.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION, "user-1", "b-1", Map.of()), "key-4")
        );

        verify(realTimeDeliveryService, never()).pushNotification(eq("inactive"), any());
        verify(realTimeDeliveryService).pushNotification(eq("user-1"), any());
    }

    @Test
    void pushFailureDoesNotBreakNotifyOrDeliverOnce() {
        doThrow(new RuntimeException("ws down"))
                .when(realTimeDeliveryService).pushNotification(anyString(), any());

        assertDoesNotThrow(() ->
                service.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED, "user-1", "b-1", Map.of())));
        NotificationDelivery result = assertDoesNotThrow(() -> service.deliverOnce(
                new NotificationEvent(NotificationType.COMPLETION_CONFIRM_REMINDER, "user-1", "b-1", Map.of()),
                "key-ok"
        ));
        assertEquals(NotificationDelivery.DELIVERED, result);
        verify(emailSender, org.mockito.Mockito.times(2)).sendEmail(eq(EmailType.NOTIFICATION), eq("u@test.local"), any());
    }
}
