package com.gamagerecruiters.marketplace.modules.search.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyService;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.SemanticRateLimiter;
import com.gamagerecruiters.marketplace.modules.search.service.ComparisonSummaryService;

@WebMvcTest(ComparisonSummaryController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class ComparisonSummaryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ComparisonSummaryService comparisonSummaryService;
    @MockitoBean
    private SemanticRateLimiter rateLimiter;
    @MockitoBean
    private AiApiKeyService aiApiKeyService;
    @MockitoBean
    private TokenService tokenService;
    @MockitoBean
    private UserInternalService userInternalService;

    @Test
    void allowsAnonymousComparisonSummary() throws Exception {
        when(comparisonSummaryService.summarize(any(), eq(null))).thenReturn(response(
                ComparisonSummaryService.STATUS_APPLIED));

        mockMvc.perform(post("/api/v1/search/comparison-summary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingIds\":[\"listing-1\",\"listing-2\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.summary").value("Ada offers the best value."));
    }

    @Test
    void rateLimitReturnsDeterministicFallback() throws Exception {
        doThrow(new RateLimitExceededException(30)).when(rateLimiter).check(anyString());
        when(comparisonSummaryService.fallback(any(),
                eq(ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED)))
                .thenReturn(response(ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED));

        mockMvc.perform(post("/api/v1/search/comparison-summary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingIds\":[\"listing-1\",\"listing-2\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FALLBACK_RATE_LIMITED"));

        verify(comparisonSummaryService).validate(any(ComparisonSummaryRequest.class));
    }

    private ComparisonSummaryResponse response(String status) {
        return new ComparisonSummaryResponse(
                "Ada offers the best value.",
                status,
                List.of("listing-1", "listing-2"));
    }
}
