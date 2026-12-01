package com.gamagerecruiters.marketplace.modules.payment.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.Writer;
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
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

/**
 * Verifies transaction reporting HTTP contracts and finance-area
 * authorization through the actual application security configuration.
 */
@WebMvcTest(AdminTransactionController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class AdminTransactionControllerSecurityTest {

    private static final String TRANSACTIONS = "/api/v1/admin/transactions";

    private static final String EXPORT = TRANSACTIONS + "/export";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private FinancialReportingFacade reportingFacade;

    @Test
    void rejectsUnauthenticatedRequests() throws Exception {

        for (String endpoint : List.of(TRANSACTIONS, EXPORT)) {

            mockMvc.perform(get(endpoint)
                    .param("from", FROM.toString())
                    .param("to", TO.toString()))
                    .andExpect(status().isUnauthorized());
        }

        verifyNoInteractions(reportingFacade);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "ADMIN", "SUPPORT_ADMIN", "MODERATOR",
            "CUSTOMER", "PROVIDER"
    })
    void rejectsUnauthorizedRoles(Role role) throws Exception {

        String auth = bearer(role);

        for (String endpoint : List.of(TRANSACTIONS, EXPORT)) {

            mockMvc.perform(get(endpoint)
                    .param("from", FROM.toString())
                    .param("to", TO.toString())
                    .header("Authorization", auth))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(reportingFacade);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "FINANCE_ADMIN", "SUPER_ADMIN"
    })
    void authorizedRolesCanReadTransactions(Role role)
            throws Exception {

        when(reportingFacade.getTransactionReport(
                FROM, TO, 0, 10))
                .thenReturn(emptyReport(0, 10));

        mockMvc.perform(get(TRANSACTIONS)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.rows").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.summary.currency").value("LKR"));

        verify(reportingFacade)
                .getTransactionReport(FROM, TO, 0, 10);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "FINANCE_ADMIN", "SUPER_ADMIN"
    })
    void authorizedRolesCanExportTransactions(Role role)
            throws Exception {

        doAnswer(invocation -> {

            Writer writer = invocation.getArgument(2);
            writer.write("transactionId,bookingId\r\n");

            return null;

        }).when(reportingFacade)
                .exportTransactionReportCsv(
                        eq(FROM), eq(TO), any(Writer.class));

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(header().string(
                        "Content-Disposition",
                        "attachment; filename=\"transactions.csv\""))
                .andExpect(content().string(
                        "transactionId,bookingId\r\n"));

        verify(reportingFacade)
                .exportTransactionReportCsv(
                        eq(FROM), eq(TO), any(Writer.class));
    }

    @Test
    void bindsExplicitPagination() throws Exception {

        when(reportingFacade.getTransactionReport(
                FROM, TO, 2, 20))
                .thenReturn(emptyReport(2, 20));

        mockMvc.perform(get(TRANSACTIONS)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .param("page", "2")
                .param("size", "20")
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(20));

        verify(reportingFacade)
                .getTransactionReport(FROM, TO, 2, 20);
    }

    @ParameterizedTest
    @CsvSource({
            "-1,10",
            "0,0",
            "0,101",
            "1001,100",
            "2147483647,100",
            "abc,10",
            "0,abc"
    })
    void rejectsInvalidPagination(String page, String size)
            throws Exception {

        mockMvc.perform(get(TRANSACTIONS)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .param("page", page)
                .param("size", size)
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(reportingFacade);
    }

    @Test
    void rejectsInvalidDateRanges() throws Exception {

        String auth = bearer(Role.FINANCE_ADMIN);

        for (String endpoint : List.of(TRANSACTIONS, EXPORT)) {

            mockMvc.perform(get(endpoint)
                    .param("from", TO.toString())
                    .param("to", FROM.toString())
                    .header("Authorization", auth))
                    .andExpect(status().isBadRequest());

            mockMvc.perform(get(endpoint)
                    .param("from", FROM.toString())
                    .param("to", FROM.toString())
                    .header("Authorization", auth))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(reportingFacade);
    }

    @Test
    void rejectsMissingAndMalformedDates() throws Exception {

        String auth = bearer(Role.FINANCE_ADMIN);

        for (String endpoint : List.of(TRANSACTIONS, EXPORT)) {

            mockMvc.perform(get(endpoint)
                    .param("to", TO.toString())
                    .header("Authorization", auth))
                    .andExpect(status().isBadRequest());

            mockMvc.perform(get(endpoint)
                    .param("from", "invalid-date")
                    .param("to", TO.toString())
                    .header("Authorization", auth))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(reportingFacade);
    }

    private AdminTransactionReportResponse emptyReport(
            int page, int size) {

        BigDecimal zero = new BigDecimal("0.00");

        var summary = new AdminTransactionReportSummary(
                0L, 0L, zero, zero, zero, zero, "LKR");

        return new AdminTransactionReportResponse(
                FROM, TO, summary, List.of(),
                page, size, 0L, 0L);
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