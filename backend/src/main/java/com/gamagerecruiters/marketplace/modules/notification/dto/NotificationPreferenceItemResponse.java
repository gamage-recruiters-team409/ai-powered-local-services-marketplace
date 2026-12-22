package com.gamagerecruiters.marketplace.modules.notification.dto;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

public record NotificationPreferenceItemResponse(
        NotificationType type,
        String label,
        String description,
        String category,
        boolean emailEnabled,
        boolean mandatory,
        boolean defaultEnabled
) {
}
