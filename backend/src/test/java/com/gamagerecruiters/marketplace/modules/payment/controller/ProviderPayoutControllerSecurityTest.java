package com.gamagerecruiters.marketplace.modules.payment.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.payment.config.PayoutProperties;
import com.gamagerecruiters.marketplace.modules.payment.service.PayoutService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutHistoryService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementPdfService;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutHistoryResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse.AllocationItem;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;

/**
 * Verifies provider payout policy and history access through the application's
 * Spring Security configuration and JWT authentication filter.
 *
 * Financial services and token validation are mocked, while the
 * HTTP authorization rules and payout configuration remain active.
 */
@WebMvcTest(controllers = ProviderPayoutController.class, properties = "app.payment.payout.minimum-amount=7500.50")
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        PayoutProperties.class
})
@ActiveProfiles("test")
class ProviderPayoutControllerSecurityTest {

    private static final String POLICY_URL = "/api/v1/provider/payouts/policy";
    private static final String HISTORY_URL = "/api/v1/provider/payouts/history";

    private static final String STATEMENT_URL =
            "/api/v1/provider/payouts/payout-1/statement";

    private static final String DOWNLOAD_URL =
            STATEMENT_URL + "/download";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PayoutService payoutService;

    @MockitoBean
    private ProviderPayoutHistoryService payoutHistoryService;

    @MockitoBean
    private ProviderPayoutStatementService payoutStatementService;

    @MockitoBean
    private ProviderPayoutStatementPdfService payoutStatementPdfService;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @Test
    void policyEndpointRejectsUnauthenticatedRequests()
            throws Exception {

        mockMvc.perform(get(POLICY_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));

        verifyNoInteractions(payoutService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = "PROVIDER", mode = EnumSource.Mode.EXCLUDE)
    void policyEndpointRejectsEveryNonProviderRole(Role role)
            throws Exception {

        String token = authenticateAs(role);

        mockMvc.perform(get(POLICY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("ACCESS_DENIED"));

        verifyNoInteractions(payoutService);
    }

    @Test
    void policyEndpointReturnsConfiguredMinimumForProvider()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        mockMvc.perform(get(POLICY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.minimumAmount").value(7500.50))
                .andExpect(jsonPath("$.providerId").doesNotExist())
                .andExpect(jsonPath("$.requestKey").doesNotExist())
                .andExpect(jsonPath("$.payoutId").doesNotExist());

        // Reading policy must not initiate financial operations.
        verifyNoInteractions(payoutService);
    }

    @Test
    void policyEndpointIgnoresClientSuppliedPolicyValues()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        mockMvc.perform(get(POLICY_URL)
                .param("providerId", "another-provider")
                .param("currency", "USD")
                .param("minimumAmount", "0.01")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.minimumAmount").value(7500.50));

        verifyNoInteractions(payoutService);
    }

    @Test
    void policyEndpointRejectsInvalidToken()
            throws Exception {

        String token = "invalid-test-token";

        when(tokenService.validateToken(token)).thenReturn(false);

        mockMvc.perform(get(POLICY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(payoutService);
    }

    @Test
    void historyRejectsUnauthenticatedRequests() throws Exception {
        mockMvc.perform(get(HISTORY_URL))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = "PROVIDER", mode = EnumSource.Mode.EXCLUDE)
    void historyRejectsEveryNonProviderRole(Role role) throws Exception {
        String token = authenticateAs(role);

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @Test
    void historyReturnsDefaultPageForAuthenticatedProvider()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutHistoryService.getHistory(
                "user-provider", null, null, null, null, 0, 10))
                .thenReturn(emptyHistory(0, 10));

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.summary.totalPaidAmount").value(0))
                .andExpect(jsonPath("$.summary.pendingCount").value(0))
                .andExpect(jsonPath("$.summary.processingCount").value(0))
                .andExpect(jsonPath("$.summary.failedCount").value(0))
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));

        verify(payoutHistoryService).getHistory(
                "user-provider", null, null, null, null, 0, 10);

        verifyNoInteractions(payoutService);
    }

    @Test
    void historyBindsFiltersAndIgnoresClientSuppliedProviderId()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        when(payoutHistoryService.getHistory(
                "user-provider", "payout-1", PayoutStatus.PAID,
                from, to, 1, 20))
                .thenReturn(emptyHistory(1, 20));

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token)
                .param("providerId", "another-provider")
                .param("search", "payout-1")
                .param("status", "PAID")
                .param("from", from.toString())
                .param("to", to.toString())
                .param("page", "1")
                .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20));

        verify(payoutHistoryService).getHistory(
                "user-provider", "payout-1", PayoutStatus.PAID,
                from, to, 1, 20);

        verifyNoInteractions(payoutService);
    }

    @Test
    void historyRejectsUnsupportedStatus() throws Exception {
        String token = authenticateAs(Role.PROVIDER);

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token)
                .param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @Test
    void historyRejectsMalformedDate() throws Exception {
        String token = authenticateAs(Role.PROVIDER);

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token)
                .param("from", "invalid-date"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @Test
    void historyRejectsMalformedPage() throws Exception {
        String token = authenticateAs(Role.PROVIDER);

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token)
                .param("page", "invalid"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @Test
    void historyRejectsInvalidToken() throws Exception {
        String token = "invalid-history-token";

        when(tokenService.validateToken(token)).thenReturn(false);

        mockMvc.perform(get(HISTORY_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    @Test
    void statementRejectsUnauthenticatedRequests() throws Exception {

        mockMvc.perform(get(STATEMENT_URL))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(
                payoutStatementService,
                payoutStatementPdfService);
    }

    @Test
    void downloadRejectsUnauthenticatedRequests() throws Exception {

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(
                payoutStatementService,
                payoutStatementPdfService);
    }

    @ParameterizedTest
    @EnumSource(
            value = Role.class,
            names = "PROVIDER",
            mode = EnumSource.Mode.EXCLUDE)
    void statementAndDownloadRejectNonProviderRoles(Role role)
            throws Exception {

        String token = authenticateAs(role);

        mockMvc.perform(get(STATEMENT_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                payoutStatementService,
                payoutStatementPdfService);
    }

    @ParameterizedTest
    @EnumSource(PayoutStatus.class)
    void statementReturnsVerifiedStatusAndFinancialAmounts(
            PayoutStatus payoutStatus) throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutStatementService.getStatement(
                "user-provider", "payout-1"))
                .thenReturn(statementFor(payoutStatus));

        var result = mockMvc.perform(get(STATEMENT_URL)
                .header("Authorization", "Bearer " + token)
                .param("providerId", "another-provider"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.payoutId").value("payout-1"))
                .andExpect(jsonPath("$.providerId").value("user-provider"))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.payoutType").value("MANUAL"))
                .andExpect(jsonPath("$.status").value(payoutStatus.name()))
                .andExpect(jsonPath("$.requestedAmount").value(7500.50))
                .andExpect(jsonPath("$.totalAllocatedAmount").value(7500.50))
                .andExpect(jsonPath("$.allocations.length()").value(2))
                .andExpect(jsonPath("$.allocations[0].bookingId")
                        .value("booking-1"))
                .andExpect(jsonPath("$.allocations[0].allocatedAmount")
                        .value(2500.10))
                .andExpect(jsonPath("$.downloadAvailable")
                        .value(payoutStatus == PayoutStatus.PAID))
                .andExpect(jsonPath("$.requestKey").doesNotExist())
                .andExpect(jsonPath("$.transferReference").doesNotExist())
                .andExpect(jsonPath("$.processedBy").doesNotExist())
                .andExpect(jsonPath("$.failureReason").doesNotExist());

        if (payoutStatus == PayoutStatus.PAID) {

            result.andExpect(
                    jsonPath("$.paidAmount").value(7500.50));

        } else if (payoutStatus == PayoutStatus.FAILED) {

            result.andExpect(
                    jsonPath("$.paidAmount").value(0));

        } else {

            result.andExpect(
                    jsonPath("$.paidAmount").doesNotExist());
        }

        verify(payoutStatementService).getStatement(
                "user-provider", "payout-1");

        verifyNoInteractions(
                payoutStatementPdfService,
                payoutService,
                payoutHistoryService);
    }

    @Test
    void statementPreservesForeignOrMissingPayoutRejection()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutStatementService.getStatement(
                "user-provider", "payout-1"))
                .thenThrow(new ApiException(
                        HttpStatus.NOT_FOUND,
                        "PAYOUT_NOT_FOUND",
                        "Payout not found"));

        mockMvc.perform(get(STATEMENT_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(404));

        verifyNoInteractions(payoutStatementPdfService);
    }

    @Test
    void downloadReturnsPdfAttachmentWithSecurityHeaders()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        // PDF validity is independently tested by the PDF service tests.
        byte[] pdf = "%PDF-1.7\nmock-pdf-response"
                .getBytes(StandardCharsets.US_ASCII);

        when(payoutStatementPdfService.generate(
                "user-provider", "payout-1"))
                .thenReturn(pdf);

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token)
                .param("providerId", "another-provider"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(
                        MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(pdf))
                .andExpect(header().string(
                        "Content-Disposition",
                        "attachment; filename=\"payout-statement.pdf\""))
                .andExpect(header().string(
                        "Content-Length",
                        String.valueOf(pdf.length)))
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(header().string(
                        "X-Content-Type-Options", "nosniff"));

        verify(payoutStatementPdfService).generate(
                "user-provider", "payout-1");

        verifyNoInteractions(
                payoutStatementService,
                payoutService,
                payoutHistoryService);
    }

    @Test
    void downloadPreservesForeignPayoutRejectionAsJson()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutStatementPdfService.generate(
                "user-provider", "payout-1"))
                .thenThrow(new ApiException(
                        HttpStatus.NOT_FOUND,
                        "PAYOUT_NOT_FOUND",
                        "Payout not found"));

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(header().doesNotExist(
                        "Content-Disposition"));
    }

    @Test
    void downloadPreservesNonPaidRejectionAsJson()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutStatementPdfService.generate(
                "user-provider", "payout-1"))
                .thenThrow(new ApiException(
                        HttpStatus.CONFLICT,
                        "PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                        "Only confirmed paid payouts can be downloaded"));

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(header().doesNotExist(
                        "Content-Disposition"));
    }

    @Test
    void downloadPreservesGenerationFailureAsJson()
            throws Exception {

        String token = authenticateAs(Role.PROVIDER);

        when(payoutStatementPdfService.generate(
                "user-provider", "payout-1"))
                .thenThrow(new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "PAYOUT_STATEMENT_GENERATION_FAILED",
                        "Unable to generate payout statement"));

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(header().doesNotExist(
                        "Content-Disposition"));
    }

    @Test
    void statementAndDownloadRejectInvalidTokens()
            throws Exception {

        String token = "invalid-statement-token";

        when(tokenService.validateToken(token)).thenReturn(false);

        mockMvc.perform(get(STATEMENT_URL)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(DOWNLOAD_URL)
                .accept(MediaType.APPLICATION_PDF)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(
                payoutStatementService,
                payoutStatementPdfService);
    }

    private ProviderPayoutStatementResponse statementFor(
            PayoutStatus payoutStatus) {

        Instant requestedAt =
                Instant.parse("2026-11-20T08:00:00Z");

        Instant updatedAt =
                Instant.parse("2026-11-22T09:30:00Z");

        BigDecimal amount = new BigDecimal("7500.50");

        boolean paid = payoutStatus == PayoutStatus.PAID;

        BigDecimal paidAmount = paid
                ? amount
                : payoutStatus == PayoutStatus.FAILED
                        ? new BigDecimal("0.00")
                        : null;

        return new ProviderPayoutStatementResponse(
                "payout-1",
                "user-provider",
                "MANUAL",
                "LKR",
                payoutStatus,
                requestedAt,
                updatedAt,
                paid ? updatedAt : null,
                List.of(
                        new AllocationItem(
                                "booking-1",
                                "payment-1",
                                new BigDecimal("2500.10")),
                        new AllocationItem(
                                "booking-2",
                                "payment-2",
                                new BigDecimal("5000.40"))),
                amount,
                amount,
                paidAmount,
                paid);
    }

    private ProviderPayoutHistoryResponse emptyHistory(
            int page, int size) {

        return new ProviderPayoutHistoryResponse(
                "LKR",
                new ProviderPayoutHistoryResponse.Summary(
                        new BigDecimal("0.00"), 0, 0, 0),
                List.of(),
                page, size, 0, 0);
    }

    /**
     * Supplies an active user identity recognized by the JWT filter.
     */
    private String authenticateAs(Role role) {

        String token = "test-token-" + role.name().toLowerCase();
        String userId = "user-" + role.name().toLowerCase();

        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);

        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);

        when(userInternalService.getById(userId)).thenReturn(user);

        return token;
    }
}