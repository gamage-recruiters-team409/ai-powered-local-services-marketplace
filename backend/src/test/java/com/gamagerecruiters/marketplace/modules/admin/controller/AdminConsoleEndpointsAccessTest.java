package com.gamagerecruiters.marketplace.modules.admin.controller;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.DispatchStatus;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.DisputesByReason;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.MetricItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.NeedsAttentionQueue;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.QueueItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.VelocityData;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminPageResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.CompletionRateHistorySection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.ProviderDirectorySection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse.TopProvidersSection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminReportResponse;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAuditLogService;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminDashboardService;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminProviderAnalyticsService;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminReportsService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

@WebMvcTest({
        AdminDashboardController.class,
        AdminAuditLogController.class,
        AdminProviderAnalyticsController.class,
        AdminReportsController.class
})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class AdminConsoleEndpointsAccessTest {

    private static final String DASHBOARD_URL = "/api/v1/admin/dashboard";
    private static final String AUDIT_LOGS_URL = "/api/v1/admin/audit-logs";
    private static final String PROVIDER_ANALYTICS_URL = "/api/v1/admin/provider-analytics";
    private static final String REPORTS_URL = "/api/v1/admin/reports/dispute";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private AdminDashboardService dashboardService;

    @MockitoBean
    private AdminAuditLogService auditLogService;

    @MockitoBean
    private AdminProviderAnalyticsService providerAnalyticsService;

    @MockitoBean
    private AdminReportsService reportsService;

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
    @DisplayName("Unauthenticated requests to admin console screens are rejected (401)")
    void unauthenticatedReturns401() throws Exception {
        mockMvc.perform(get(DASHBOARD_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(AUDIT_LOGS_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(PROVIDER_ANALYTICS_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(REPORTS_URL)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SUPPORT_ADMIN", "MODERATOR", "FINANCE_ADMIN", "CUSTOMER", "PROVIDER"})
    @DisplayName("Non-ADMIN roles receive 403 on admin console screens")
    void nonAdminReturns403(Role role) throws Exception {
        String auth = bearer(role);
        mockMvc.perform(get(DASHBOARD_URL).header("Authorization", auth)).andExpect(status().isForbidden());
        mockMvc.perform(get(AUDIT_LOGS_URL).header("Authorization", auth)).andExpect(status().isForbidden());
        mockMvc.perform(get(PROVIDER_ANALYTICS_URL).header("Authorization", auth)).andExpect(status().isForbidden());
        mockMvc.perform(get(REPORTS_URL).header("Authorization", auth)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("ADMIN role can access dashboard, audit log, provider analytics, and reports (200)")
    void adminCanAccessAllScreens() throws Exception {
        String auth = bearer(Role.ADMIN);

        // 1. Dashboard
        AdminDashboardResponse dashRes = new AdminDashboardResponse(
                MetricItem.available(18L, "DisputeService", Map.of("highPriorityCount", 3L, "deltaToday", 2L)),
                MetricItem.available(3L, "DisputeService", Map.of("urgent", true)),
                MetricItem.unavailable("WP06 Messaging / WP08 Reviews", "No facade"),
                MetricItem.available(7L, "OperationsDashboardService", Map.of("requiresAction", true)),
                new VelocityData(true, "DisputeService", 14.0, 18.4, List.of()),
                new DisputesByReason(true, "DisputeService", 142, "No-show", List.of()),
                List.of(),
                new NeedsAttentionQueue(
                        new QueueItem(3, true, "Urgent", "/admin/disputes"),
                        new QueueItem(7, true, "Action required", "/admin/operations/overdue"),
                        new QueueItem(5, true, "SLA", "/admin/operations/late"),
                        new QueueItem(4, true, "Review", "/admin/operations/repeat"),
                        new DispatchStatus("ONLINE", "Active", true)
                )
        );
        when(dashboardService.getDashboard(any())).thenReturn(dashRes);

        mockMvc.perform(get(DASHBOARD_URL).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openDisputes.value").value(18))
                .andExpect(jsonPath("$.reportedContent.available").value(false))
                .andExpect(jsonPath("$.reportedContent.source").value("WP06 Messaging / WP08 Reviews"));

        // 2. Audit logs
        when(auditLogService.search(eq(Role.ADMIN), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(AdminPageResponse.from(org.springframework.data.domain.Page.empty()));

        mockMvc.perform(get(AUDIT_LOGS_URL).header("Authorization", auth))
                .andExpect(status().isOk());

        // 3. Provider analytics
        AdminProviderAnalyticsResponse analyticsRes = new AdminProviderAnalyticsResponse(
                AdminProviderAnalyticsResponse.MetricItem.unavailable("WP02 Provider Verification", "No facade"),
                AdminProviderAnalyticsResponse.MetricItem.unavailable("WP08 Reviews", "No facade"),
                AdminProviderAnalyticsResponse.MetricItem.unavailable("WP05 Booking System", "No facade"),
                AdminProviderAnalyticsResponse.MetricItem.unavailable("WP05 Booking System", "No facade"),
                new TopProvidersSection(false, "WP05 Booking System", "No facade", List.of()),
                new CompletionRateHistorySection(false, "WP05 Booking System", "No facade", 92.0, List.of()),
                new ProviderDirectorySection(List.of(), 0, 20, 0, 0)
        );
        when(providerAnalyticsService.getAnalytics(any(), any(), any(), anyInt(), anyInt(), any())).thenReturn(analyticsRes);

        mockMvc.perform(get(PROVIDER_ANALYTICS_URL).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProviders.available").value(false))
                .andExpect(jsonPath("$.completionRate.source").value("WP05 Booking System"));

        // 4. Reports
        AdminReportResponse reportRes = AdminReportResponse.available("dispute", "DisputeService",
                List.of(Map.of("opened", 5)), Map.of("totalOpened", 5), 0, 20, 1, 1);
        when(reportsService.generateReport(eq("dispute"), any(), any(), anyInt(), anyInt())).thenReturn(reportRes);

        mockMvc.perform(get(REPORTS_URL).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("dispute"))
                .andExpect(jsonPath("$.available").value(true));
    }

    @Test
    @DisplayName("SUPER_ADMIN has read-only view access to all admin console screens (200)")
    void superAdminHasReadOnlyView() throws Exception {
        String auth = bearer(Role.SUPER_ADMIN);

        when(dashboardService.getDashboard(any())).thenReturn(new AdminDashboardResponse(
                null, null, null, null, null, null, List.of(), null
        ));
        mockMvc.perform(get(DASHBOARD_URL).header("Authorization", auth))
                .andExpect(status().isOk());

        when(auditLogService.search(eq(Role.SUPER_ADMIN), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(AdminPageResponse.from(org.springframework.data.domain.Page.empty()));
        mockMvc.perform(get(AUDIT_LOGS_URL).header("Authorization", auth))
                .andExpect(status().isOk());

        when(providerAnalyticsService.getAnalytics(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new AdminProviderAnalyticsResponse(null, null, null, null, null, null, null));
        mockMvc.perform(get(PROVIDER_ANALYTICS_URL).header("Authorization", auth))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Audit Log CSV export returns CSV media type and proper headers")
    void auditLogCsvExport() throws Exception {
        String auth = bearer(Role.ADMIN);
        byte[] csvBytes = "\uFEFFTime,Admin,Role,Action,Target,Details\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(auditLogService.exportCsv(eq(Role.ADMIN), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AdminAuditLogService.CsvExport(csvBytes, "audit-log-2026-11-30.csv", 1));

        mockMvc.perform(get(AUDIT_LOGS_URL).param("format", "csv").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-log-2026-11-30.csv\""))
                .andExpect(header().string("X-Export-Rows", "1"))
                .andExpect(content().contentType("text/csv;charset=UTF-8"));
    }

    @Test
    @DisplayName("Audit Log CSV export sanitizes header injection in filename")
    void auditLogCsvExportSanitizesFilename() throws Exception {
        String auth = bearer(Role.ADMIN);
        when(auditLogService.exportCsv(eq(Role.ADMIN), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AdminAuditLogService.CsvExport(
                        new byte[0], "report.csv\r\nX-Injected: yes", 0));

        mockMvc.perform(get(AUDIT_LOGS_URL).param("format", "csv").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"report.csv__X-Injected__yes\""))
                .andExpect(header().doesNotExist("X-Injected"));
    }

    @Test
    @DisplayName("Reports CSV export on unavailable report returns 503 SERVICE_UNAVAILABLE")
    void unavailableReportCsvReturns503() throws Exception {
        String auth = bearer(Role.ADMIN);
        when(reportsService.exportReportCsv(any(), eq("category-performance"), any(), any()))
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "REPORT_SOURCE_UNAVAILABLE", "Category performance report connects once WP03 Catalog and WP07 Payments integrations are available"));

        mockMvc.perform(get("/api/v1/admin/reports/category-performance")
                        .param("format", "csv")
                        .header("Authorization", auth))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("REPORT_SOURCE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("Reports PDF export returns 501 NOT_IMPLEMENTED")
    void pdfReportReturns501() throws Exception {
        String auth = bearer(Role.ADMIN);
        mockMvc.perform(get("/api/v1/admin/reports/dispute")
                        .param("format", "pdf")
                        .header("Authorization", auth))
                .andExpect(status().isNotImplemented())
                .andExpect(jsonPath("$.error").value("PDF_REPORT_PRINT_VIEW_ONLY"));
    }
}
