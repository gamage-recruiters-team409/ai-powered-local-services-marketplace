package com.gamagerecruiters.marketplace.modules.search.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyService;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.search.dto.AiMatchClickRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticFilters;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticInterpretation;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticRanking;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticRateLimiter;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticSearchService;
import com.gamagerecruiters.marketplace.modules.search.service.SearchAnalyticsService;

@WebMvcTest(SemanticSearchController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class SemanticSearchControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SemanticSearchService semanticSearchService;
    @MockitoBean
    private SemanticRateLimiter semanticRateLimiter;
    @MockitoBean
    private AiApiKeyService aiApiKeyService;
    @MockitoBean
    private SearchAnalyticsService analyticsService;
    @MockitoBean
    private RateLimitService rateLimitService;
    @MockitoBean
    private TokenService tokenService;
    @MockitoBean
    private UserInternalService userInternalService;

    @Test
    void postSemanticSearchAllowsAnonymousAccess() throws Exception {
        when(semanticSearchService.search(any(), any())).thenReturn(response(SemanticSearchService.STATUS_APPLIED));

        mockMvc.perform(post("/api/v1/search/semantic")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"plumber\",\"location\":\"Colombo\",\"page\":0,\"size\":12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interpretation.status").value("APPLIED"));
    }

    @Test
    void aiMatchClickEndpointAllowsAnonymousAccessAndRecordsEvent() throws Exception {
        mockMvc.perform(post("/api/v1/search/ai-match-click")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"plumber\",\"location\":\"Colombo\",\"providerId\":\"provider-1\"}"))
                .andExpect(status().isNoContent());

        verify(rateLimitService).check(
                eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT),
                eq("127.0.0.1"),
                eq(30),
                any());
        verify(analyticsService).recordAiMatchClick(
                new AiMatchClickRequest("plumber", "Colombo", "provider-1"));
    }

    @Test
    void aiMatchClickAcceptsTrimmedAnonymousPayload() throws Exception {
        mockMvc.perform(post("/api/v1/search/ai-match-click")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"  plumber  \",\"location\":\" Colombo \",\"providerId\":\" provider-1 \"}"))
                .andExpect(status().isNoContent());

        verify(analyticsService).recordAiMatchClick(
                new AiMatchClickRequest("  plumber  ", " Colombo ", " provider-1 "));
    }

    @Test
    void aiMatchClickIgnoresInvalidPayloadWithoutFailingRequest() throws Exception {
        mockMvc.perform(post("/api/v1/search/ai-match-click")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"plumber\",\"location\":\"Colombo\"}"))
                .andExpect(status().isNoContent());

        verify(rateLimitService).check(
                eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT),
                eq("127.0.0.1"),
                eq(30),
                any());
        verify(analyticsService).recordAiMatchClick(any());
    }

    @Test
    void aiMatchClickRateLimitIgnoresSpoofedForwardedForHeader() throws Exception {
        String[] spoofed = {"203.0.113.1", "203.0.113.2", "203.0.113.3"};

        for (String forwardedFor : spoofed) {
            mockMvc.perform(post("/api/v1/search/ai-match-click")
                            .header("X-Forwarded-For", forwardedFor)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"plumber\",\"location\":\"Colombo\",\"providerId\":\"provider-1\"}"))
                    .andExpect(status().isNoContent());
        }

        verify(rateLimitService, times(spoofed.length)).check(
                eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT),
                eq("127.0.0.1"),
                eq(30),
                any());
        verify(rateLimitService, never()).check(
                eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT),
                argThat(ip -> ip.startsWith("203.0.113.")),
                eq(30),
                any());
    }

    @Test
    void aiMatchClickIsBoundedWhenRateLimitExceeded() throws Exception {
        doThrow(new RateLimitExceededException(12))
                .when(rateLimitService)
                .check(eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT), anyString(), eq(30), any());
        doNothing().when(analyticsService).recordAiMatchClick(any());

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/search/ai-match-click")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"plumber\",\"location\":\"Colombo\",\"providerId\":\"provider-1\"}"))
                    .andExpect(status().isNoContent());
        }

        verify(analyticsService, never()).recordAiMatchClick(any());
        verify(rateLimitService, times(3)).check(
                eq(SemanticSearchController.AI_MATCH_CLICK_RATE_LIMIT),
                anyString(),
                eq(30),
                any());
    }

    @Test
    void getSemanticSearchRemainsProtected() throws Exception {
        mockMvc.perform(get("/api/v1/search/semantic"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void malformedBodyUsesExistingErrorEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/search/semantic")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST"));
    }

    @Test
    void rateLimitReturnsHttp200KeywordFallback() throws Exception {
        doThrow(new RateLimitExceededException(30)).when(semanticRateLimiter).check(anyString());
        when(semanticSearchService.fallbackSearch(any(), eq(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED)))
                .thenReturn(response(SemanticSearchService.STATUS_FALLBACK_RATE_LIMITED));

        mockMvc.perform(post("/api/v1/search/semantic")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"plumber\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interpretation.status").value("FALLBACK_RATE_LIMITED"));
    }

    private SemanticSearchResponse response(String status) {
        return new SemanticSearchResponse(
                List.of(),
                0,
                20,
                0L,
                new SemanticInterpretation(status, "plumber", SemanticFilters.empty(), List.of(), List.of()),
                new SemanticRanking("search_default", Map.of())
        );
    }
}
