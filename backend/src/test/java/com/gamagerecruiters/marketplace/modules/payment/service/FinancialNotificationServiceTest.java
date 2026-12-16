package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

class FinancialNotificationServiceTest {

    private final NotificationService notifications = mock(NotificationService.class);
    private final FinancialNotificationService service = new FinancialNotificationService(notifications);

    @AfterEach
    void clearTransactionState() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void sendsThroughSharedServiceOnlyInsideAnActiveTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        service.send("PAYMENT_SUCCESSFUL", "customer-1", "booking-1");

        ArgumentCaptor<NotificationEvent> event = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notifications).notify(event.capture());
        assertEquals(NotificationType.PAYMENT_SUCCESSFUL, event.getValue().type());
        assertEquals("customer-1", event.getValue().recipientUserId());
        assertEquals("booking-1", event.getValue().bookingId());
    }

    @Test
    void doesNotSendWithoutBothSynchronizationAndAnActiveTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        service.send("PAYMENT_SUCCESSFUL", "customer-1", "booking-1");
        TransactionSynchronizationManager.clearSynchronization();

        TransactionSynchronizationManager.setActualTransactionActive(true);
        service.send("PAYMENT_SUCCESSFUL", "customer-1", "booking-1");

        verifyNoInteractions(notifications);
    }
}
