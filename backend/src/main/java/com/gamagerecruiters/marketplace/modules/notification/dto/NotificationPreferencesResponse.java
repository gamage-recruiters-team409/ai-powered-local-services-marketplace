package com.gamagerecruiters.marketplace.modules.notification.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record NotificationPreferencesResponse(
        String userId,
        Map<String, Boolean> preferences,
        List<NotificationPreferenceItemResponse> items,
        Instant updatedAt
) {
}
