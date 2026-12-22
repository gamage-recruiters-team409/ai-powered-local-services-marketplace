package com.gamagerecruiters.marketplace.modules.booking.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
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
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancellationPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingCancellationService;

@WebMvcTest(BookingCancellationController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class BookingCancellationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private BookingCancellationService cancellationService;

    private void mockUser(String token, String userId, Role role) {
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);
        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(userId)).thenReturn(user);
    }

    @Test
    @DisplayName("CUSTOMER cancels with a reason → 200 CANCELLED_BY_CUSTOMER")
    void customerCancels() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(cancellationService.cancel(eq("b-1"), any())).thenReturn(new CancelBookingResponse("b-1", "BK-1",
                BookingStatus.CANCELLED_BY_CUSTOMER, Instant.parse("2026-11-30T06:00:00Z"), true, 1, 30));

        mockMvc.perform(post("/api/v1/bookings/b-1/cancel").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"CHANGE_OF_PLANS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED_BY_CUSTOMER"))
                .andExpect(jsonPath("$.cancellationsInWindow").value(1));
    }

    @Test
    @DisplayName("PROVIDER can call cancel too (the service decides what is allowed)")
    void providerCancels() throws Exception {
        mockUser("prov-token", "prov-1", Role.PROVIDER);
        when(cancellationService.cancel(eq("b-1"), any())).thenReturn(new CancelBookingResponse("b-1", "BK-1",
                BookingStatus.CANCELLED_BY_PROVIDER, Instant.parse("2026-11-30T06:00:00Z"), false, 0, 30));

        mockMvc.perform(post("/api/v1/bookings/b-1/cancel").header("Authorization", "Bearer prov-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"EMERGENCY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countsTowardsLimit").value(false));
    }

    @Test
    @DisplayName("Without a reason → 400 VALIDATION_FAILED; unknown reason → 400; service not called")
    void reasonRequired() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);

        mockMvc.perform(post("/api/v1/bookings/b-1/cancel").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        mockMvc.perform(post("/api/v1/bookings/b-1/cancel").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"BORED\"}"))
                .andExpect(status().isBadRequest());
        verify(cancellationService, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("ADMIN cannot cancel here (403); not logged in → 401")
    void roles() throws Exception {
        mockUser("admin-token", "admin-1", Role.ADMIN);

        mockMvc.perform(post("/api/v1/bookings/b-1/cancel").header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"OTHER\",\"note\":\"x\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/bookings/b-1/cancellation")).andExpect(status().isUnauthorized());
        verify(cancellationService, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("Preview → 200 with reasons and the 30-day count")
    void preview() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(cancellationService.preview("b-1")).thenReturn(new CancellationPreviewResponse("b-1", "BK-1",
                BookingStatus.PENDING_PROVIDER, BookingParty.CUSTOMER, true, null, true, true, 2, 30, 3, 5,
                List.of(new CancellationPreviewResponse.ReasonOption("CHANGE_OF_PLANS", "Change of plans", false),
                        new CancellationPreviewResponse.ReasonOption("OTHER", "Other", true))));

        mockMvc.perform(get("/api/v1/bookings/b-1/cancellation").header("Authorization", "Bearer cust-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.withdraw").value(true))
                .andExpect(jsonPath("$.cancellationsInWindow").value(2))
                .andExpect(jsonPath("$.reasons[1].noteRequired").value(true));
    }
}
