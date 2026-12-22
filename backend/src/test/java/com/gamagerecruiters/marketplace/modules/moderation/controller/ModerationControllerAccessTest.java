package com.gamagerecruiters.marketplace.modules.moderation.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationCsvExporter;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationService;

/** Area access for the moderation console (WP09): MODERATOR writes; MODERATOR + SUPER_ADMIN read; others 403; no token 401. */
@WebMvcTest(ModerationController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class ModerationControllerAccessTest {

    private static final String BASE = "/api/v1/admin/moderation";
    private static final String DECISION_BODY = "{\"action\":\"REJECT\",\"note\":\"Not upheld after review.\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;
    @MockitoBean
    private UserInternalService userInternalService;
    @MockitoBean
    private ModerationService moderationService;
    @MockitoBean
    private ModerationCsvExporter csvExporter;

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

    @Test
    @DisplayName("moderation endpoints return 401 without a token")
    void unauthenticated() throws Exception {
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/dashboard")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/flagged-messages")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch(BASE + "/c1").contentType(MediaType.APPLICATION_JSON).content(DECISION_BODY))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"MODERATOR", "SUPER_ADMIN"})
    @DisplayName("MODERATOR and SUPER_ADMIN can read")
    void readsAllowed(Role role) throws Exception {
        when(moderationService.listFlaggedMessages(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new ModerationMessagePageResponse(java.util.List.of(), 0, 20, 0, 0));
        mockMvc.perform(get(BASE + "/dashboard").header("Authorization", bearer(role)))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE).header("Authorization", bearer(role)))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/flagged-messages").header("Authorization", bearer(role)))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER", "ADMIN", "SUPPORT_ADMIN", "FINANCE_ADMIN"})
    @DisplayName("other roles cannot read (403) — ADMIN is not in the moderation area (incl. flagged messages)")
    void readsForbidden(Role role) throws Exception {
        mockMvc.perform(get(BASE + "/dashboard").header("Authorization", bearer(role)))
                .andExpect(status().isForbidden());
        // AUTH CAVEAT: the flagged-message queue (message items) is MODERATOR/SUPER_ADMIN only — ADMIN must not reach it.
        mockMvc.perform(get(BASE + "/flagged-messages").header("Authorization", bearer(role)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("flagged-messages rejects an unknown flagSource with 400")
    void flaggedMessagesInvalidFilterIsBadRequest() throws Exception {
        mockMvc.perform(get(BASE + "/flagged-messages?flagSource=NOPE")
                .header("Authorization", bearer(Role.MODERATOR)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("MODERATOR can decide a case")
    void moderatorCanWrite() throws Exception {
        when(moderationService.decide(any(), any(), any())).thenReturn(null);
        mockMvc.perform(patch(BASE + "/c1").header("Authorization", bearer(Role.MODERATOR))
                .contentType(MediaType.APPLICATION_JSON).content(DECISION_BODY)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("SUPER_ADMIN is read-only: deciding a case is 403")
    void superAdminCannotWrite() throws Exception {
        mockMvc.perform(patch(BASE + "/c1").header("Authorization", bearer(Role.SUPER_ADMIN))
                .contentType(MediaType.APPLICATION_JSON).content(DECISION_BODY)).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER", "ADMIN", "SUPPORT_ADMIN", "FINANCE_ADMIN"})
    @DisplayName("other roles cannot write (403)")
    void writesForbidden(Role role) throws Exception {
        mockMvc.perform(patch(BASE + "/c1").header("Authorization", bearer(role))
                .contentType(MediaType.APPLICATION_JSON).content(DECISION_BODY)).andExpect(status().isForbidden());
    }
}
