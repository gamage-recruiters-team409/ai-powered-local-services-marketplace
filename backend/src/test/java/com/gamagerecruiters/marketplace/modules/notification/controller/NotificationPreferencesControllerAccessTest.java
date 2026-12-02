package com.gamagerecruiters.marketplace.modules.notification.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferenceItemResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationPreferenceService;

@WebMvcTest(NotificationPreferencesController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class NotificationPreferencesControllerAccessTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private NotificationPreferenceService preferenceService;

    @Test
    void guestGetsUnauthorizedOnPreferenceEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/preferences")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/notifications/preferences")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferences\":{\"REVIEW_INVITATION\":true}}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(preferenceService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER", "ADMIN"})
    void authenticatedUsersCanGetAndUpdateOwnPreferences(Role role) throws Exception {
        NotificationPreferencesResponse sample = new NotificationPreferencesResponse(
                "user-" + role.name(),
                Map.of("REVIEW_INVITATION", true),
                List.of(new NotificationPreferenceItemResponse(
                        NotificationType.REVIEW_INVITATION, "Review invitations",
                        "Optional invitation emails.", "REVIEW", true, false, false)),
                Instant.parse("2026-12-01T10:00:00Z")
        );
        when(preferenceService.getMyPreferences()).thenReturn(sample);
        when(preferenceService.updateMyPreferences(any())).thenReturn(sample);

        String auth = bearer(role);
        mockMvc.perform(get("/api/v1/notifications/preferences").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences.REVIEW_INVITATION").value(true));

        mockMvc.perform(put("/api/v1/notifications/preferences")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferences\":{\"REVIEW_INVITATION\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences.REVIEW_INVITATION").value(true));

        verify(preferenceService).getMyPreferences();
        verify(preferenceService).updateMyPreferences(any());
    }

    @Test
    void disablingMandatoryTypeReturns422AndUnknownTypeReturns400() throws Exception {
        String auth = bearer(Role.CUSTOMER);
        when(preferenceService.updateMyPreferences(any()))
                .thenThrow(new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "MANDATORY_NOTIFICATION_TYPE", "Mandatory notification email cannot be disabled"))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST,
                        "UNKNOWN_NOTIFICATION_TYPE", "Unknown notification type"));

        mockMvc.perform(put("/api/v1/notifications/preferences")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferences\":{\"PAYMENT_SUCCESSFUL\":false}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("MANDATORY_NOTIFICATION_TYPE"));

        mockMvc.perform(put("/api/v1/notifications/preferences")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferences\":{\"UNKNOWN_KEY\":false}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("UNKNOWN_NOTIFICATION_TYPE"));
    }

    private String bearer(Role role) {
        String token = "token-" + role.name();
        String userId = "user-" + role.name();
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);
        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(userId)).thenReturn(user);
        return "Bearer " + token;
    }
}
