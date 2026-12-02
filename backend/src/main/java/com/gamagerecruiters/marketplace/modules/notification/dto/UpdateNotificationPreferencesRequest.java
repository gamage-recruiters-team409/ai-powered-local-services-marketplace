package com.gamagerecruiters.marketplace.modules.notification.dto;

import java.util.Map;

import jakarta.validation.constraints.NotNull;

public record UpdateNotificationPreferencesRequest(
        @NotNull(message = "Preferences map is required")
        Map<String, Boolean> preferences
) {
}
