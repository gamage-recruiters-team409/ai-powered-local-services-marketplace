package com.gamagerecruiters.marketplace.modules.payment.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.OutputStream;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import com.gamagerecruiters.marketplace.modules.payment.service.AdminReconciliationExportService;

/**
 * Verifies reconciliation export authorization and HTTP contracts
 * using the actual application security configuration.
 */
@WebMvcTest(AdminReconciliationExportController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class AdminReconciliationExportControllerSecurityTest {

    private static final String EXPORT = "/api/v1/admin/reconciliation/export";

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private AdminReconciliationExportService exportService;

    @Test
    void rejectsUnauthenticatedRequests() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", TO.toString()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(exportService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "ADMIN", "SUPPORT_ADMIN", "MODERATOR",
            "CUSTOMER", "PROVIDER"
    })
    void rejectsUnauthorizedRoles(Role role) throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .header("Authorization", bearer(role)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(exportService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {
            "FINANCE_ADMIN", "SUPER_ADMIN"
    })
    void authorizedRolesCanDownloadExport(Role role)
            throws Exception {

        doAnswer(invocation -> {

            OutputStream output = invocation.getArgument(2);

            ZipOutputStream zip = new ZipOutputStream(output);

            zip.putNextEntry(new ZipEntry("transactions.csv"));
            zip.closeEntry();
            zip.finish();
            zip.flush();

            return null;

        }).when(exportService).export(
                eq(FROM), eq(TO), any(OutputStream.class));

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(content()
                        .contentTypeCompatibleWith("application/zip"))
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(header().string(
                        "Content-Disposition",
                        "attachment; filename=\"reconciliation.zip\""))
                .andExpect(result -> {

                    byte[] body = result.getResponse()
                            .getContentAsByteArray();

                    org.junit.jupiter.api.Assertions.assertTrue(
                            body.length > 4);

                    org.junit.jupiter.api.Assertions.assertEquals(
                            (byte) 'P', body[0]);

                    org.junit.jupiter.api.Assertions.assertEquals(
                            (byte) 'K', body[1]);
                });

        verify(exportService).export(
                eq(FROM), eq(TO), any(OutputStream.class));
    }

    @Test
    void rejectsReversedDateRange() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", TO.toString())
                .param("to", FROM.toString())
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsEqualDateBoundaries() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", FROM.toString())
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsMissingStartDate() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("to", TO.toString())
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsMissingEndDate() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsMalformedDate() throws Exception {

        mockMvc.perform(get(EXPORT)
                .param("from", "invalid-date")
                .param("to", TO.toString())
                .header("Authorization",
                        bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsExcessiveIntervalBeforeExporting() throws Exception {
        mockMvc.perform(get(EXPORT)
                .param("from", FROM.toString())
                .param("to", FROM.plusSeconds(90L * 86400 + 1).toString())
                .header("Authorization", bearer(Role.FINANCE_ADMIN)))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("Content-Disposition"));

        verifyNoInteractions(exportService);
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