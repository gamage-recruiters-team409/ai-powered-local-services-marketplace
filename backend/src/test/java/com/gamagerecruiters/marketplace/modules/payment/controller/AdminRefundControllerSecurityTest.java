package com.gamagerecruiters.marketplace.modules.payment.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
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
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundPageResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminRefundRetrievalService;

/**
 * Verifies administrative refund retrieval and finance-area authorization.
 */
@WebMvcTest(AdminRefundController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class AdminRefundControllerSecurityTest {

    private static final String REFUNDS = "/api/v1/admin/refunds";
    private static final String DETAILS = REFUNDS + "/refund-1";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private AdminRefundRetrievalService refundService;

    @Test
    void rejectsUnauthenticatedRequests() throws Exception {

        for (String endpoint : List.of(REFUNDS, DETAILS)) {
            mockMvc.perform(get(endpoint))
                    .andExpect(status().isUnauthorized());
        }

        verifyNoInteractions(refundService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "ADMIN", "SUPPORT_ADMIN", "MODERATOR",
            "CUSTOMER", "PROVIDER"
    })
    void rejectsUnauthorizedRoles(Role role) throws Exception {

        String auth = bearer(role);

        for (String endpoint : List.of(REFUNDS, DETAILS)) {
            mockMvc.perform(get(endpoint)
                    .header("Authorization", auth))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(refundService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "FINANCE_ADMIN", "SUPER_ADMIN"
    })
    void authorizedRolesCanReadRefundList(Role role)
            throws Exception {

        when(refundService.getRefunds(
                null, null, null, null, 0, 10))
                .thenReturn(emptyPage(0, 10));

        mockMvc.perform(get(REFUNDS)
                .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath(
                        "$.summary.processingRefunds").value(0))
                .andExpect(jsonPath(
                        "$.summary.completedRefunds").value(0))
                .andExpect(jsonPath(
                        "$.summary.failedRefunds").value(0));

        verify(refundService).getRefunds(
                null, null, null, null, 0, 10);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "FINANCE_ADMIN", "SUPER_ADMIN"
    })
    void authorizedRolesCanReadRefundDetails(Role role)
            throws Exception {

        when(refundService.getRefundDetails("refund-1"))
                .thenReturn(refund());

        mockMvc.perform(get(DETAILS)
                .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.refundId").value("refund-1"))
                .andExpect(jsonPath("$.paymentId").value("payment-1"))
                .andExpect(jsonPath("$.bookingId").value("booking-1"))
                .andExpect(jsonPath("$.amount").value(4500))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.idempotencyKey").doesNotExist())
                .andExpect(jsonPath("$.reservation").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());

        verify(refundService).getRefundDetails("refund-1");
    }

    @ParameterizedTest
    @EnumSource(RefundStatus.class)
    void bindsSupportedStatusFilters(RefundStatus refundStatus)
            throws Exception {

        when(refundService.getRefunds(
                refundStatus, null, null, null, 0, 10))
                .thenReturn(emptyPage(0, 10));

        mockMvc.perform(get(REFUNDS)
                .param("status", refundStatus.name())
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isOk());

        verify(refundService).getRefunds(
                refundStatus, null, null, null, 0, 10);
    }

    @Test
    void bindsSearchDatesAndPagination() throws Exception {

        when(refundService.getRefunds(
                RefundStatus.SUCCEEDED,
                "booking-1", FROM, TO, 2, 20))
                .thenReturn(emptyPage(2, 20));

        mockMvc.perform(get(REFUNDS)
                .param("status", "SUCCEEDED")
                .param("search", "booking-1")
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .param("page", "2")
                .param("size", "20")
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(20));

        verify(refundService).getRefunds(
                RefundStatus.SUCCEEDED,
                "booking-1", FROM, TO, 2, 20);
    }

    @ParameterizedTest
    @CsvSource({
            "-1,10",
            "0,0",
            "0,101",
            "10001,10",
            "abc,10",
            "0,abc"
    })
    void rejectsInvalidPagination(String page, String size)
            throws Exception {

        mockMvc.perform(get(REFUNDS)
                .param("page", page)
                .param("size", size)
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refundService);
    }

    @Test
    void rejectsUnsupportedStatus() throws Exception {

        mockMvc.perform(get(REFUNDS)
                .param("status", "APPROVED")
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refundService);
    }

    @Test
    void rejectsExcessiveSearchLength() throws Exception {

        mockMvc.perform(get(REFUNDS)
                .param("search", "x".repeat(129))
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refundService);
    }

    @Test
    void rejectsInvalidDateRanges() throws Exception {

        String auth = bearer(Role.FINANCE_ADMIN);

        mockMvc.perform(get(REFUNDS)
                .param("from", TO.toString())
                .param("to", FROM.toString())
                .header("Authorization", auth))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(REFUNDS)
                .param("from", FROM.toString())
                .param("to", FROM.toString())
                .header("Authorization", auth))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refundService);
    }

    @Test
    void rejectsMalformedDate() throws Exception {

        mockMvc.perform(get(REFUNDS)
                .param("from", "invalid-date")
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refundService);
    }

    @Test
    void returnsNotFoundForMissingRefund() throws Exception {

        when(refundService.getRefundDetails("refund-1"))
                .thenThrow(new ApiException(
                        HttpStatus.NOT_FOUND,
                        "REFUND_NOT_FOUND",
                        "Refund operation not found"));

        mockMvc.perform(get(DETAILS)
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isNotFound());

        verify(refundService).getRefundDetails("refund-1");
    }

    private AdminRefundPageResponse emptyPage(int page, int size) {

        return new AdminRefundPageResponse(
                List.of(),
                page,
                size,
                0L,
                0,
                new AdminRefundPageResponse.RefundSummary(
                        0L, 0L, 0L, 0L, 0L));
    }

    private AdminRefundResponse refund() {

        return new AdminRefundResponse(
                "refund-1",
                "payment-1",
                "booking-1",
                null,
                new BigDecimal("4500.00"),
                "LKR",
                RefundStatus.PROCESSING,
                null,
                FROM,
                FROM,
                null);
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