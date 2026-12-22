package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;

class NotificationServicePreferencesTest {

    private UserInternalService users;
    private NotificationRepository repository;
    private EmailSender emailSender;
    private MongoTemplate mongoTemplate;
    private NotificationPreferenceService preferenceService;
    private NotificationServiceImpl service;

    @BeforeEach
    void setUp() {
        users = mock(UserInternalService.class);
        repository = mock(NotificationRepository.class);
        emailSender = mock(EmailSender.class);
        mongoTemplate = mock(MongoTemplate.class);
        preferenceService = mock(NotificationPreferenceService.class);
        service = new NotificationServiceImpl(
                users,
                repository,
                new NotificationDataSanitizer(),
                Runnable::run,
                Runnable::run,
                emailSender,
                new NotificationTextBuilder(),
                mongoTemplate,
                preferenceService
        );
        when(users.getContactById("user-1"))
                .thenReturn(new UserInternalService.UserContact("user-1", "User", "user@test.local", UserStatus.ACTIVE));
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
        when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("accepted"));
    }

    @Test
    void disabledOptionalEmailSkipsEmailButStillCreatesInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.BOOKING_RESPONSE_REMINDER))
                .thenReturn(false);

        service.notify(new NotificationEvent(
                NotificationType.BOOKING_RESPONSE_REMINDER, "user-1", "booking-1", Map.of()));

        verify(repository).save(any(Notification.class));
        verifyNoInteractions(emailSender);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(), update.capture(), eq(Notification.class));
        assertEquals("SKIPPED", update.getValue().getUpdateObject().get("$set", Document.class).getString("emailStatus"));
    }

    @Test
    void enabledOptionalEmailSendsEmailAndCreatesInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.REVIEW_INVITATION))
                .thenReturn(true);

        service.notify(new NotificationEvent(
                NotificationType.REVIEW_INVITATION, "user-1", "booking-1", Map.of()));

        verify(repository).save(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void mandatoryTypeAlwaysSendsEmailEvenIfPreferenceMockReturnsFalse() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.PAYMENT_SUCCESSFUL))
                .thenReturn(false);

        service.notify(new NotificationEvent(
                NotificationType.PAYMENT_SUCCESSFUL, "user-1", "booking-1", Map.of()));

        verify(repository).save(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void preferenceLookupFailureSuppressesOptionalEmailWithoutBlockingInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.BOOKING_RESPONSE_REMINDER))
                .thenThrow(new RuntimeException("Preference store unavailable"));

        service.notify(new NotificationEvent(
                NotificationType.BOOKING_RESPONSE_REMINDER, "user-1", "booking-1", Map.of()));

        verify(repository).save(any(Notification.class));
        verifyNoInteractions(emailSender);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(), update.capture(), eq(Notification.class));
        assertEquals("SKIPPED", update.getValue().getUpdateObject().get("$set", Document.class).getString("emailStatus"));
    }

    @Test
    void preferenceLookupFailureDoesNotAffectMandatoryEmails() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.PAYMENT_SUCCESSFUL))
                .thenThrow(new RuntimeException("Preference store unavailable"));

        service.notify(new NotificationEvent(
                NotificationType.PAYMENT_SUCCESSFUL, "user-1", "booking-1", Map.of()));

        verify(repository).save(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void deliverOnceDisabledOptionalEmailSkipsEmailButStillDeliversInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.BOOKING_RESPONSE_REMINDER))
                .thenReturn(false);

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.BOOKING_RESPONSE_REMINDER, "user-1", "booking-1", Map.of()),
                "BOOKING_RESPONSE_REMINDER:booking-1:user-1");

        assertEquals(NotificationDelivery.DELIVERED, result);
        ArgumentCaptor<Notification> inserted = ArgumentCaptor.forClass(Notification.class);
        verify(mongoTemplate).insert(inserted.capture());
        assertEquals("BOOKING_RESPONSE_REMINDER:booking-1:user-1", inserted.getValue().getDeliveryKey());
        verify(repository, never()).save(any());
        verifyNoInteractions(emailSender);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(), update.capture(), eq(Notification.class));
        assertEquals("SKIPPED", update.getValue().getUpdateObject().get("$set", Document.class).getString("emailStatus"));
    }

    @Test
    void deliverOnceEnabledOptionalEmailSendsEmailAndDeliversInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.REVIEW_INVITATION))
                .thenReturn(true);

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.REVIEW_INVITATION, "user-1", "booking-1", Map.of()),
                "REVIEW_INVITATION:booking-1:user-1");

        assertEquals(NotificationDelivery.DELIVERED, result);
        verify(mongoTemplate).insert(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void deliverOnceMandatoryTypeAlwaysSendsEmailEvenIfPreferenceMockReturnsFalse() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.PAYMENT_SUCCESSFUL))
                .thenReturn(false);

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.PAYMENT_SUCCESSFUL, "user-1", "booking-1", Map.of()),
                "PAYMENT_SUCCESSFUL:booking-1:user-1");

        assertEquals(NotificationDelivery.DELIVERED, result);
        verify(mongoTemplate).insert(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void deliverOncePreferenceLookupFailureSuppressesOptionalEmailWithoutBlockingInAppNotification() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.BOOKING_RESPONSE_REMINDER))
                .thenThrow(new RuntimeException("Preference store unavailable"));

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.BOOKING_RESPONSE_REMINDER, "user-1", "booking-1", Map.of()),
                "BOOKING_RESPONSE_REMINDER:fail-closed:user-1");

        assertEquals(NotificationDelivery.DELIVERED, result);
        verify(mongoTemplate).insert(any(Notification.class));
        verifyNoInteractions(emailSender);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(), update.capture(), eq(Notification.class));
        assertEquals("SKIPPED", update.getValue().getUpdateObject().get("$set", Document.class).getString("emailStatus"));
    }

    @Test
    void deliverOncePreferenceLookupFailureDoesNotAffectMandatoryEmails() {
        when(preferenceService.isEmailEnabled("user-1", NotificationType.PAYMENT_SUCCESSFUL))
                .thenThrow(new RuntimeException("Preference store unavailable"));

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.PAYMENT_SUCCESSFUL, "user-1", "booking-1", Map.of()),
                "PAYMENT_SUCCESSFUL:fail-open-mandatory:user-1");

        assertEquals(NotificationDelivery.DELIVERED, result);
        verify(mongoTemplate).insert(any(Notification.class));
        verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("user@test.local"), any());
    }

    @Test
    void deliverOnceDuplicateDeliveryKeyReturnsAlreadyDeliveredWithoutSendingEmail() {
        when(mongoTemplate.insert(any(Notification.class)))
                .thenThrow(new DuplicateKeyException("duplicate deliveryKey"));

        NotificationDelivery result = service.deliverOnce(
                new NotificationEvent(NotificationType.BOOKING_RESPONSE_REMINDER, "user-1", "booking-1", Map.of()),
                "BOOKING_RESPONSE_REMINDER:dup:user-1");

        assertEquals(NotificationDelivery.ALREADY_DELIVERED, result);
        verifyNoInteractions(emailSender);
        verifyNoInteractions(preferenceService);
    }
}
