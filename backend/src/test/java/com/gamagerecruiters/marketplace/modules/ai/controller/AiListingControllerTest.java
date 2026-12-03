package com.gamagerecruiters.marketplace.modules.ai.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionRequest;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionResponse;
import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.ai.service.AiListingDescriptionService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

@WebMvcTest(AiListingController.class)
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
class AiListingControllerTest {

    private static final String ENDPOINT = "/api/v1/ai/listings/description";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AiListingDescriptionService listingDescriptionService;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    private void mockAuth(String userId, Role role) {
        String token = "mock-token-" + role.name();
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);

        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@example.com");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(userId)).thenReturn(user);
    }

    private AiListingDescriptionRequest validRequest() {
        return new AiListingDescriptionRequest(
                "Expert House Painting",
                "Home Improvement",
                "Interior and exterior painting in Colombo",
                "Quality painting services.",
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                false
        );
    }

    @Test
    @DisplayName("PROVIDER role: returns 200 with generated description response")
    void providerReturns200WithDescription() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        AiListingDescriptionResponse response = new AiListingDescriptionResponse(
                "Transform your home with expert painting services...",
                Instant.parse("2026-11-29T10:00:00Z"),
                false,
                4,
                List.of()
        );
        when(listingDescriptionService.generateDescription(eq("provider-1"), any())).thenReturn(response);

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Transform your home with expert painting services..."))
                .andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.advisory").value(true))
                .andExpect(jsonPath("$.remainingToday").value(4))
                .andExpect(jsonPath("$.screeningIssues").isArray());
    }

    @Test
    @DisplayName("Unauthenticated request returns 401 UNAUTHORIZED")
    void unauthenticatedReturns401() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(listingDescriptionService);
    }

    @Test
    @DisplayName("F4: Valid multiline existingDescription with paragraphs and tabs returns 200")
    void multilineExistingDescriptionReturns200() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);
        when(listingDescriptionService.generateDescription(any(), any()))
                .thenReturn(new com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionResponse(
                        "Generated description", java.time.Instant.now(), false, 4, List.of()
                ));

        AiListingDescriptionRequest validRequest = new AiListingDescriptionRequest(
                "Valid Title",
                "Category",
                "Key points",
                "Paragraph one.\n\nParagraph two.\r\n\tIndented line.",
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                false
        );

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("F4: Control characters other than CR/LF/TAB in existingDescription return 400")
    void controlCharacterInExistingDescriptionReturns400() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        for (String badDesc : List.of("Bad\u0000text", "Bad\u0007text")) {
            AiListingDescriptionRequest invalidRequest = new AiListingDescriptionRequest(
                    "Valid Title",
                    "Category",
                    "Key points",
                    badDesc,
                    AiTone.PROFESSIONAL,
                    AiLength.MEDIUM,
                    false
            );

            mockMvc.perform(post(ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(invalidRequest)))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(listingDescriptionService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "ADMIN", "SUPER_ADMIN", "SUPPORT_ADMIN", "MODERATOR", "FINANCE_ADMIN"})
    @DisplayName("Non-PROVIDER roles return 403 ACCESS_DENIED")
    void nonProviderRolesReturn403(Role role) throws Exception {
        mockAuth("user-1", role);

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-" + role.name())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(listingDescriptionService);
    }

    @Test
    @DisplayName("Blank title returns 400 VALIDATION_FAILED with fieldErrors")
    void blankTitleReturns400() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        AiListingDescriptionRequest invalidRequest = new AiListingDescriptionRequest(
                "   ",
                "Category",
                "Key points",
                null,
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                false
        );

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(listingDescriptionService);
    }

    @Test
    @DisplayName("Title exceeding 120 characters returns 400")
    void titleExceeding120CharsReturns400() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        AiListingDescriptionRequest invalidRequest = new AiListingDescriptionRequest(
                "T".repeat(121),
                "Category",
                "Key points",
                null,
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                false
        );

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(listingDescriptionService);
    }

    @Test
    @DisplayName("Existing description exceeding 3000 characters returns 400")
    void existingDescriptionExceeding3000CharsReturns400() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        AiListingDescriptionRequest invalidRequest = new AiListingDescriptionRequest(
                "Valid Title",
                "Category",
                "Key points",
                "D".repeat(3001),
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                false
        );

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(listingDescriptionService);
    }

    @Test
    @DisplayName("AiLimitReachedException maps to 429 AI_LIMIT_REACHED with Retry-After header")
    void limitReachedMapsTo429() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        when(listingDescriptionService.generateDescription(any(), any()))
                .thenThrow(new AiLimitReachedException("Daily limit reached", 1800));

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1800"))
                .andExpect(jsonPath("$.error").value("AI_LIMIT_REACHED"));
    }

    @Test
    @DisplayName("AiGatewayException with INVALID_REQUEST maps to 400 AI_INVALID_REQUEST")
    void gatewayInvalidRequestMapsTo400() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        when(listingDescriptionService.generateDescription(any(), any()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.INVALID_REQUEST, "Invalid prompt"));

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("AI_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("AiGatewayException with RATE_LIMITED maps to 429 AI_LIMIT_REACHED")
    void gatewayRateLimitedMapsTo429() throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        when(listingDescriptionService.generateDescription(any(), any()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "Provider rate limit"));

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value("AI_LIMIT_REACHED"));
    }

    @ParameterizedTest
    @EnumSource(value = AiGatewayErrorCode.class, names = {"NOT_CONFIGURED", "UNAVAILABLE", "TIMEOUT", "PROVIDER_ERROR", "FEATURE_NOT_ALLOWED"})
    @DisplayName("Gateway provider errors map to 503 AI_UNAVAILABLE")
    void gatewayErrorsMapTo503(AiGatewayErrorCode code) throws Exception {
        mockAuth("provider-1", Role.PROVIDER);

        when(listingDescriptionService.generateDescription(any(), any()))
                .thenThrow(new AiGatewayException(code, "Gateway issue"));

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer mock-token-PROVIDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("AI_UNAVAILABLE"));
    }
}
