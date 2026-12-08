package com.gamagerecruiters.marketplace.modules.booking.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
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
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPageResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.ClosedDaysResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingListService;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingListService.Viewer;
import com.gamagerecruiters.marketplace.modules.booking.service.ClosedDaysService;

@WebMvcTest(BookingBrowseController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class BookingBrowseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private BookingListService listService;

    @MockitoBean
    private ClosedDaysService closedDaysService;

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
    @DisplayName("Customer search passes status, sort, dates, search text and page → 200")
    void customerSearch() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        var statuses = EnumSet.of(BookingStatus.EXPIRED, BookingStatus.DECLINED);
        when(listService.list(Viewer.CUSTOMER, statuses, "date_desc", "2026-12-01", "2026-12-31", "BK-1", 1, 10))
                .thenReturn(new BookingPageResponse<>(List.of(), 1, 10, 0, 0));

        mockMvc.perform(get("/api/v1/bookings/customer/search")
                        .param("status", "EXPIRED,DECLINED").param("sort", "date_desc")
                        .param("from", "2026-12-01").param("to", "2026-12-31").param("q", "BK-1")
                        .param("page", "1").header("Authorization", "Bearer cust-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1));

        verify(listService).list(Viewer.CUSTOMER, statuses, "date_desc", "2026-12-01", "2026-12-31", "BK-1", 1, 10);
    }

    @Test
    @DisplayName("Provider counts → status map; customer counts by a provider → 403")
    void counts() throws Exception {
        mockUser("prov-token", "prov-1", Role.PROVIDER);
        when(listService.counts(Viewer.PROVIDER, null, null, null)).thenReturn(Map.of(BookingStatus.CONFIRMED, 3L));

        mockMvc.perform(get("/api/v1/bookings/provider/counts").header("Authorization", "Bearer prov-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.CONFIRMED").value(3));

        mockMvc.perform(get("/api/v1/bookings/customer/counts").header("Authorization", "Bearer prov-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Closed days for a customer → 200; no token → 401")
    void closedDays() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);
        when(closedDaysService.getClosedDays("prov-1", "2026-12-01", "2026-12-31")).thenReturn(
                new ClosedDaysResponse("prov-1", "2026-12-01", "2026-12-31", List.of("2026-12-06"),
                        List.of("2026-12-16")));

        mockMvc.perform(get("/api/v1/bookings/closed-days").param("providerId", "prov-1")
                        .param("from", "2026-12-01").param("to", "2026-12-31")
                        .header("Authorization", "Bearer cust-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daysOff[0]").value("2026-12-06"))
                .andExpect(jsonPath("$.blockedDates[0]").value("2026-12-16"));

        mockMvc.perform(get("/api/v1/bookings/closed-days").param("providerId", "prov-1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Unknown status in search → 400, list not called")
    void badStatus() throws Exception {
        mockUser("cust-token", "cust-1", Role.CUSTOMER);

        mockMvc.perform(get("/api/v1/bookings/customer/search").param("status", "NOPE")
                        .header("Authorization", "Bearer cust-token"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(listService);
    }
}
