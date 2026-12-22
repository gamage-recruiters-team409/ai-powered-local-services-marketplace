package com.gamagerecruiters.marketplace.modules.ai.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.ArgumentMatchers.anyBoolean;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiDisputeSummaryResponse;
import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.service.AiDisputeSummaryService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

@WebMvcTest(AiDisputeController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AiExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class AiDisputeControllerTest {

    private static final String ENDPOINT = "/api/v1/ai/disputes/disp-123/summary";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private AiDisputeSummaryService disputeSummaryService;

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
    @DisplayName("Unauthenticated request returns 401 UNAUTHORIZED")
    void unauthenticated() throws Exception {
        mockMvc.perform(post(ENDPOINT))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));

        verifyNoInteractions(disputeSummaryService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER", "SUPPORT_ADMIN", "MODERATOR", "FINANCE_ADMIN"})
    @DisplayName("Unauthorized roles receive 403 ACCESS_DENIED")
    void unauthorizedRolesReceive403(Role role) throws Exception {
        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(role)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("ACCESS_DENIED"));

        verifyNoInteractions(disputeSummaryService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "SUPER_ADMIN"})
    @DisplayName("Authorized roles (ADMIN, SUPER_ADMIN) succeed with 200 OK")
    void authorizedRolesSucceed(Role role) throws Exception {
        AiDisputeSummaryResponse res = new AiDisputeSummaryResponse(
                "disp-123", "Neutral dispute summary", Instant.now(), false, 25
        );
        when(disputeSummaryService.summarizeDispute(eq("disp-123"), any(), eq(role), anyBoolean()))
                .thenReturn(res);

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disputeId").value("disp-123"))
                .andExpect(jsonPath("$.summary").value("Neutral dispute summary"))
                .andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.advisory").value(true))
                .andExpect(jsonPath("$.remainingToday").value(25));
    }

    @Test
    @DisplayName("DisputeService 404 DISPUTE_NOT_FOUND propagates unchanged")
    void disputeNotFoundPropagates() throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new ResourceNotFoundException("DISPUTE_NOT_FOUND", "Dispute not found"));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("DISPUTE_NOT_FOUND"));
    }

    @Test
    @DisplayName("DisputeService 403 NOT_DISPUTE_PARTY propagates unchanged")
    void notDisputePartyPropagates() throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new ApiException(HttpStatus.FORBIDDEN, "NOT_DISPUTE_PARTY", "Not authorized"));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("NOT_DISPUTE_PARTY"));
    }

    @Test
    @DisplayName("AiGatewayErrorCode.INVALID_REQUEST maps to 400 AI_INVALID_REQUEST")
    void gatewayInvalidRequestMapsTo400() throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.INVALID_REQUEST, "Invalid request"));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("AI_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("AiGatewayErrorCode.RATE_LIMITED maps to 429 AI_LIMIT_REACHED with Retry-After header")
    void gatewayRateLimitedMapsTo429() throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "Rate limited"));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
                .andExpect(jsonPath("$.error").value("AI_LIMIT_REACHED"));
    }

    @Test
    @DisplayName("AiLimitReachedException maps to 429 AI_LIMIT_REACHED with Retry-After header")
    void dailyLimitReachedMapsTo429() throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new AiLimitReachedException("Daily limit reached", 1800));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1800"))
                .andExpect(jsonPath("$.error").value("AI_LIMIT_REACHED"));
    }

    @ParameterizedTest
    @EnumSource(value = AiGatewayErrorCode.class, names = {
            "NOT_CONFIGURED", "UNAVAILABLE", "TIMEOUT", "PROVIDER_ERROR", "FEATURE_NOT_ALLOWED"
    })
    @DisplayName("Gateway outage / configuration errors map to 503 AI_UNAVAILABLE")
    void gatewayErrorsMapTo503(AiGatewayErrorCode code) throws Exception {
        when(disputeSummaryService.summarizeDispute(any(), any(), any(), anyBoolean()))
                .thenThrow(new AiGatewayException(code, "Provider error"));

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("AI_UNAVAILABLE"));
    }

    @Test
    @DisplayName("Optional body: absent body, empty {}, and {regenerate:true} pass false, false, true")
    void optionalBodyPassesRegenerateFlag() throws Exception {
        AiDisputeSummaryResponse resp = new AiDisputeSummaryResponse("disp-123", "Summary", Instant.now(), false, 29);
        when(disputeSummaryService.summarizeDispute(eq("disp-123"), any(), eq(Role.ADMIN), anyBoolean()))
                .thenReturn(resp);

        mockMvc.perform(post(ENDPOINT).header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(disputeSummaryService).summarizeDispute(eq("disp-123"), any(), eq(Role.ADMIN), eq(false));

        mockMvc.perform(post(ENDPOINT)
                        .header("Authorization", bearer(Role.ADMIN))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(disputeSummaryService, org.mockito.Mockito.times(2))
                .summarizeDispute(eq("disp-123"), any(), eq(Role.ADMIN), eq(false));

        mockMvc.perform(post(ENDPOINT)
                        .header("Authorization", bearer(Role.ADMIN))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"regenerate\":true}"))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(disputeSummaryService).summarizeDispute(eq("disp-123"), any(), eq(Role.ADMIN), eq(true));
    }
}
