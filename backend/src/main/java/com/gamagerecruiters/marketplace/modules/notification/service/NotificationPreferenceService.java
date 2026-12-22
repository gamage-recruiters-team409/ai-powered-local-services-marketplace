package com.gamagerecruiters.marketplace.modules.notification.service;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.UpdateNotificationPreferencesRequest;

public interface NotificationPreferenceService {

    NotificationPreferencesResponse getMyPreferences();

    NotificationPreferencesResponse updateMyPreferences(UpdateNotificationPreferencesRequest request);

    boolean isEmailEnabled(String userId, NotificationType type);
}
