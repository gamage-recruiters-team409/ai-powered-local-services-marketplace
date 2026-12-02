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

import java.math.BigDecimal;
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
import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelSeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDecisionResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDetailsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingSeriesService;

@WebMvcTest(BookingSeriesController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class BookingSeriesControllerTest {

    private static final String CREATE_BODY = """
            {"providerId":"prov-1","listingId":"listing-1","frequency":"WEEKLY",
             "visitStarts":["2026-11-23T03:30:00Z","2026-11-30T03:30:00Z"],
             "address":{"line1":"12 Temple Road","city":"Nugegoda","district":"Colombo","postalCode":"10250"}}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private BookingSeriesService seriesService;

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
    @DisplayName("CUSTOMER previews the visits → 200 with availability per visit")
    void preview() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(seriesService.preview(any())).thenReturn(new SeriesPreviewResponse("prov-1", "listing-1",
                SeriesFrequency.WEEKLY, 60, new BigDecimal("5000.00"), "LKR", 8, 3, 1, List.of(
                new SeriesPreviewResponse.Visit(1, Instant.parse("2026-11-23T03:30:00Z"), "2026-11-23", "09:00",
                        "10:00", true),
                new SeriesPreviewResponse.Visit(2, Instant.parse("2026-11-30T03:30:00Z"), "2026-11-30", "09:00",
                        "10:00", false))));

        mockMvc.perform(post("/api/v1/bookings/series/preview").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"providerId":"prov-1","listingId":"listing-1",
                                 "firstSlotStart":"2026-11-23T03:30:00Z","frequency":"WEEKLY","visits":2}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCount").value(1))
                .andExpect(jsonPath("$.visits[1].available").value(false));
    }

    @Test
    @DisplayName("CUSTOMER creates a series → 201; missing visitStarts → 400; PROVIDER cannot create (403)")
    void create() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(seriesService.create(any())).thenReturn(new SeriesResponse("series-1", "SR-1", SeriesFrequency.WEEKLY,
                Instant.parse("2026-11-23T03:30:00Z"), Instant.parse("2026-11-20T14:30:00Z"), List.of()));

        mockMvc.perform(post("/api/v1/bookings/series").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seriesId").value("series-1"));
        mockMvc.perform(post("/api/v1/bookings/series").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"providerId":"prov-1","listingId":"listing-1","frequency":"WEEKLY",
                                 "address":{"line1":"x","city":"y","district":"Colombo","postalCode":"1"}}"""))
                .andExpect(status().isBadRequest());

        mockUser("prov-token", "prov-1", Role.PROVIDER);
        mockMvc.perform(post("/api/v1/bookings/series").header("Authorization", "Bearer prov-token")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("PROVIDER accepts / declines a series → 200; CUSTOMER cannot (403); decline needs a reason")
    void decisions() throws Exception {
        mockUser("prov-token", "prov-1", Role.PROVIDER);
        when(seriesService.accept("series-1")).thenReturn(new SeriesDecisionResponse("series-1", "SR-1",
                BookingStatus.AWAITING_PAYMENT, List.of("b-1", "b-2"), Instant.parse("2026-11-20T04:00:00Z"),
                Instant.parse("2026-11-21T04:00:00Z")));

        mockMvc.perform(post("/api/v1/bookings/series/series-1/accept").header("Authorization", "Bearer prov-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingIds.length()").value(2));
        mockMvc.perform(post("/api/v1/bookings/series/series-1/decline").header("Authorization", "Bearer prov-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        mockMvc.perform(post("/api/v1/bookings/series/series-1/accept").header("Authorization", "Bearer cust-token"))
                .andExpect(status().isForbidden());
        verify(seriesService, never()).decline(any(), any());
    }
    @Test
    @DisplayName("Details → 200 for customer or provider; cancel all → 200 for the customer, 403 for the provider")
    void detailsAndCancel() throws Exception {
        mockUser("prov-token", "prov-1", Role.PROVIDER);
        when(seriesService.details("series-1")).thenReturn(new SeriesDetailsResponse("series-1", "SR-1", "ACTIVE",
                SeriesFrequency.WEEKLY, "cust-1", "prov-1", "listing-1", "Home Cleaning", 3, 1, 2, 0, false, List.of()));
        mockMvc.perform(get("/api/v1/bookings/series/series-1").header("Authorization", "Bearer prov-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.upcoming").value(2));
        mockMvc.perform(post("/api/v1/bookings/series/series-1/cancel").header("Authorization", "Bearer prov-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"EMERGENCY\"}"))
                .andExpect(status().isForbidden());

        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(seriesService.cancelFutureVisits(eq("series-1"), any())).thenReturn(new CancelSeriesResponse("series-1",
                "SR-1", List.of("b-2", "b-3"), Instant.parse("2026-11-30T06:00:00Z"), 1, 30));
        mockMvc.perform(post("/api/v1/bookings/series/series-1/cancel").header("Authorization", "Bearer cust-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"CHANGE_OF_PLANS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledBookingIds.length()").value(2));
    }
}
