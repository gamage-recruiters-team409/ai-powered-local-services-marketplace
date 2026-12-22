package com.gamagerecruiters.marketplace.modules.notification.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationPreference;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferenceItemResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.UpdateNotificationPreferencesRequest;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationPreferenceRepository;

@Service
public class NotificationPreferenceServiceImpl implements NotificationPreferenceService {

    private static final Logger log = LoggerFactory.getLogger(NotificationPreferenceServiceImpl.class);

    private final NotificationPreferenceRepository repository;

    public NotificationPreferenceServiceImpl(NotificationPreferenceRepository repository) {
        this.repository = repository;
    }

    @Override
    public NotificationPreferencesResponse getMyPreferences() {
        String userId = requireUser();
        NotificationPreference stored = repository.findByUserId(userId).orElse(null);
        return toResponse(userId, stored);
    }

    @Override
    public NotificationPreferencesResponse updateMyPreferences(UpdateNotificationPreferencesRequest request) {
        String userId = requireUser();
        if (request == null || request.preferences() == null || request.preferences().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PREFERENCES",
                    "At least one notification preference must be provided");
        }

        // Validate every entry before modifying or persisting anything.
        Map<NotificationType, Boolean> validatedUpdates = new EnumMap<>(NotificationType.class);
        for (Map.Entry<String, Boolean> entry : request.preferences().entrySet()) {
            NotificationType type = parseType(entry.getKey());
            Boolean enabled = entry.getValue();
            if (enabled == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PREFERENCE_VALUE",
                        "Preference value cannot be null for type " + type.name());
            }
            if (NotificationPreferencePolicy.isMandatory(type) && !enabled) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MANDATORY_NOTIFICATION_TYPE",
                        "Mandatory notification email cannot be disabled: " + type.name());
            }
            validatedUpdates.put(type, enabled);
        }

        NotificationPreference saved = saveWithRetry(userId, validatedUpdates);
        return toResponse(userId, saved);
    }

    @Override
    public boolean isEmailEnabled(String userId, NotificationType type) {
        if (type == null) {
            return false;
        }
        if (NotificationPreferencePolicy.isMandatory(type)) {
            return true;
        }
        if (userId == null || userId.isBlank()) {
            return false;
        }
        try {
            NotificationPreference preference = repository.findByUserId(userId).orElse(null);
            if (preference == null || preference.getEmailPreferences() == null) {
                return NotificationPreferencePolicy.defaultEmailEnabled(type);
            }
            Boolean configured = preference.getEmailPreferences().get(type.name());
            return configured != null ? configured : NotificationPreferencePolicy.defaultEmailEnabled(type);
        } catch (Exception ex) {
            // Fail closed for optional emails so a store outage cannot override a user's opt-out.
            log.warn("Notification preference lookup failed for type={} errorType={}",
                    type.name(), ex.getClass().getSimpleName());
            return false;
        }
    }

    private NotificationPreference saveWithRetry(String userId, Map<NotificationType, Boolean> updates) {
        for (int attempt = 0; attempt < 2; attempt++) {
            NotificationPreference document = repository.findByUserId(userId).orElseGet(() -> {
                NotificationPreference created = new NotificationPreference();
                created.setUserId(userId);
                created.setEmailPreferences(new LinkedHashMap<>());
                return created;
            });
            Map<String, Boolean> merged = new LinkedHashMap<>();
            if (document.getEmailPreferences() != null) {
                merged.putAll(document.getEmailPreferences());
            }
            for (Map.Entry<NotificationType, Boolean> entry : updates.entrySet()) {
                NotificationType type = entry.getKey();
                merged.put(type.name(), NotificationPreferencePolicy.isMandatory(type) || entry.getValue());
            }
            document.setEmailPreferences(merged);
            document.setUpdatedAt(Instant.now());
            try {
                return repository.save(document);
            } catch (DuplicateKeyException | OptimisticLockingFailureException ex) {
                if (attempt == 1) {
                    throw new ApiException(HttpStatus.CONFLICT, "PREFERENCES_UPDATE_CONFLICT",
                            "Notification preferences changed concurrently. Please retry.");
                }
            }
        }
        throw new IllegalStateException("Unreachable preference save state");
    }

    private NotificationPreferencesResponse toResponse(String userId, NotificationPreference stored) {
        Map<String, Boolean> savedMap = stored == null || stored.getEmailPreferences() == null
                ? Map.of()
                : stored.getEmailPreferences();

        Map<String, Boolean> effectiveMap = new LinkedHashMap<>();
        List<NotificationPreferenceItemResponse> items = new ArrayList<>(NotificationType.values().length);

        for (NotificationType type : NotificationType.values()) {
            NotificationPreferencePolicy.TypeDescriptor descriptor = NotificationPreferencePolicy.describe(type);
            boolean effective = descriptor.mandatory()
                    ? true
                    : savedMap.getOrDefault(type.name(), descriptor.defaultEnabled());
            effectiveMap.put(type.name(), effective);
            items.add(new NotificationPreferenceItemResponse(
                    type,
                    descriptor.label(),
                    descriptor.description(),
                    descriptor.category(),
                    effective,
                    descriptor.mandatory(),
                    descriptor.defaultEnabled()
            ));
        }

        return new NotificationPreferencesResponse(
                userId,
                effectiveMap,
                items,
                stored == null ? null : stored.getUpdatedAt()
        );
    }

    private NotificationType parseType(String key) {
        if (key == null || key.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_NOTIFICATION_TYPE",
                    "Notification type cannot be blank");
        }
        try {
            return NotificationType.valueOf(key.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_NOTIFICATION_TYPE",
                    "Unknown notification type");
        }
    }

    private String requireUser() {
        String userId = CurrentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
        }
        return userId;
    }
}
