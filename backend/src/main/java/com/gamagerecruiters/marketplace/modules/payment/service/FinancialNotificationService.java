package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

/** Best-effort notifications for new financial transitions only. */
@Service
public class FinancialNotificationService {
    private final NotificationService notifications;
    public FinancialNotificationService(NotificationService notifications) {
        this.notifications = java.util.Objects.requireNonNull(notifications);
    }
    static FinancialNotificationService none() {
        return new FinancialNotificationService(event -> {});
    }
    void sendCommittedPenalty(String recipient, String bookingId) { try { notifications.deliverOnce(new NotificationEvent(NotificationType.PROVIDER_PENALTY_RECORDED, recipient, bookingId, Map.of()), "wp07:penalty:" + bookingId); } catch (RuntimeException ex) { org.slf4j.LoggerFactory.getLogger(FinancialNotificationService.class).warn("Penalty notification delivery failed"); } }
    void send(String type, String recipient, String bookingId) {
        try {
            if (!TransactionSynchronizationManager.isSynchronizationActive()
                    || !TransactionSynchronizationManager.isActualTransactionActive()) {
                return;
            }
            notifications.notify(new NotificationEvent(NotificationType.valueOf(type), recipient, bookingId, Map.of()));
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(FinancialNotificationService.class)
                    .warn("Financial notification registration failed for type {}", type);
        }
    }
}