package com.gamagerecruiters.marketplace.modules.notification.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.UpdateNotificationPreferencesRequest;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationPreferenceService;

import jakarta.validation.Valid;

@RestController
@RequestMapping(ApiPaths.API_V1)
@PreAuthorize("isAuthenticated()")
public class NotificationPreferencesController {

    private final NotificationPreferenceService preferenceService;

    public NotificationPreferencesController(NotificationPreferenceService preferenceService) {
        this.preferenceService = preferenceService;
    }

    @GetMapping("/notifications/preferences")
    public ResponseEntity<NotificationPreferencesResponse> getMyPreferences() {
        return ResponseEntity.ok(preferenceService.getMyPreferences());
    }

    @PutMapping("/notifications/preferences")
    public ResponseEntity<NotificationPreferencesResponse> updateMyPreferences(
            @Valid @RequestBody UpdateNotificationPreferencesRequest request) {
        return ResponseEntity.ok(preferenceService.updateMyPreferences(request));
    }
}
