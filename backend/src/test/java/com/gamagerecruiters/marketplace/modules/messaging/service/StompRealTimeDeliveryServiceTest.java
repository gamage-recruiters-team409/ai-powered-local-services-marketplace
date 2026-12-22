package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;

import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationResponse;

class StompRealTimeDeliveryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private SimpMessagingTemplate messagingTemplate;
    private SimpUserRegistry simpUserRegistry;
    private StompRealTimeDeliveryService deliveryService;

    @BeforeEach
    void setUp() {
        messagingTemplate = mock(SimpMessagingTemplate.class);
        simpUserRegistry = mock(SimpUserRegistry.class);
        deliveryService = new StompRealTimeDeliveryService(messagingTemplate, simpUserRegistry);
    }

    @Test
    void pushMessageSendsToUserQueueWhenSessionIsActive() {
        activeSession("provider-1");
        RealTimeMessagePayload payload = new RealTimeMessagePayload(
                "msg-1", "conv-1", "book-1", "cust-1", "Hello", MessageStatus.VISIBLE, NOW);

        deliveryService.pushMessage("provider-1", payload);

        verify(messagingTemplate).convertAndSendToUser("provider-1", "/queue/messages", payload);
    }

    @Test
    void pushNotificationSendsToUserQueueWhenSessionIsActive() {
        activeSession("cust-1");
        NotificationResponse notification = new NotificationResponse(
                "notif-1", NotificationType.BOOKING_CONFIRMED, "Booking confirmed",
                "Your booking is confirmed.", "book-1", Map.of(), NOW, null, false);

        deliveryService.pushNotification("cust-1", notification);

        verify(messagingTemplate).convertAndSendToUser("cust-1", "/queue/notifications", notification);
    }

    @Test
    void skipsPushWhenRecipientHasNoActiveSession() {
        when(simpUserRegistry.getUser("offline-1")).thenReturn(null);
        SimpUser emptyUser = mock(SimpUser.class);
        when(emptyUser.hasSessions()).thenReturn(false);
        when(simpUserRegistry.getUser("offline-2")).thenReturn(emptyUser);

        RealTimeMessagePayload payload = new RealTimeMessagePayload(
                "msg-1", "conv-1", "book-1", "cust-1", "Hello", MessageStatus.VISIBLE, NOW);
        NotificationResponse notification = new NotificationResponse(
                "notif-1", NotificationType.NEW_MESSAGE, "New message", "You received a new message.",
                "book-1", Map.of(), NOW, null, false);

        deliveryService.pushMessage("offline-1", payload);
        deliveryService.pushMessage("offline-2", payload);
        deliveryService.pushNotification("offline-1", notification);
        deliveryService.pushNotification("offline-2", notification);

        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void hiddenMessageNeverLeaksRawBody() {
        activeSession("provider-1");
        RealTimeMessagePayload leaked = new RealTimeMessagePayload(
                "msg-hidden", "conv-1", "book-1", "cust-1", "Secret abusive text", MessageStatus.HIDDEN, NOW);

        deliveryService.pushMessage("provider-1", leaked);

        ArgumentCaptor<RealTimeMessagePayload> sent = ArgumentCaptor.forClass(RealTimeMessagePayload.class);
        verify(messagingTemplate).convertAndSendToUser(eq("provider-1"), eq("/queue/messages"), sent.capture());
        assertThat(sent.getValue().status()).isEqualTo(MessageStatus.HIDDEN);
        assertThat(sent.getValue().body()).isNull();
    }

    @Test
    void brokerFailuresAreSwallowedAndNeverBreakCallers() {
        activeSession("user-1");
        doThrow(new RuntimeException("broker down"))
                .when(messagingTemplate).convertAndSendToUser(anyString(), anyString(), any());

        RealTimeMessagePayload payload = new RealTimeMessagePayload(
                "msg-1", "conv-1", "book-1", "cust-1", "Hello", MessageStatus.VISIBLE, NOW);
        NotificationResponse notification = new NotificationResponse(
                "notif-1", NotificationType.BOOKING_CONFIRMED, "Title", "Body", "book-1", Map.of(), NOW, null, false);

        assertThatCode(() -> deliveryService.pushMessage("user-1", payload)).doesNotThrowAnyException();
        assertThatCode(() -> deliveryService.pushNotification("user-1", notification)).doesNotThrowAnyException();
    }

    private void activeSession(String userId) {
        SimpUser user = mock(SimpUser.class);
        when(user.hasSessions()).thenReturn(true);
        when(simpUserRegistry.getUser(userId)).thenReturn(user);
    }
}
