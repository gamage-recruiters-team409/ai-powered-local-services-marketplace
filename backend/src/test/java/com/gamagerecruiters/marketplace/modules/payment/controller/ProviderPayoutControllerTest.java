package com.gamagerecruiters.marketplace.modules.payment.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.payment.config.PayoutProperties;
import com.gamagerecruiters.marketplace.modules.payment.dto.CreatePayoutRequest;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.service.PayoutService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutHistoryService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementPdfService;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutHistoryResponse;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;

class ProviderPayoutControllerTest {

    private static final String USER_ID = "user-provider-1";

    private PayoutService payoutService;
    private ProviderPayoutHistoryService payoutHistoryService;
    private ProviderPayoutStatementService payoutStatementService;
    private ProviderPayoutStatementPdfService payoutStatementPdfService;
    private ProviderPayoutController controller;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        payoutService = mock(PayoutService.class);
        payoutHistoryService = mock(ProviderPayoutHistoryService.class);
        payoutStatementService = mock(ProviderPayoutStatementService.class);
        payoutStatementPdfService = mock(ProviderPayoutStatementPdfService.class);
        controller = new ProviderPayoutController(
                payoutService,
                new PayoutProperties(new BigDecimal("5000.00")),
                payoutHistoryService,
                payoutStatementService,
                payoutStatementPdfService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void requestPayoutReturnsCreatedAndUsesAuthenticatedUserId() {
        authenticate(Role.PROVIDER);
        Payout payout = payout("payout-1", USER_ID);
        when(payoutService.requestPayout(
                USER_ID, "request-1", new BigDecimal("5000.00")))
                .thenReturn(payout);

        var response = controller.requestPayout(
                new CreatePayoutRequest("request-1", new BigDecimal("5000.00")));

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("payout-1", response.getBody().id());
        verify(payoutService).requestPayout(
                USER_ID, "request-1", new BigDecimal("5000.00"));
    }

    @Test
    void getMyPayoutHistoryReturnsOkAndProviderView() {
        authenticate(Role.PROVIDER);
        var page = new PageImpl<>(
                List.of(payout("payout-1", USER_ID)),
                PageRequest.of(0, 10),
                1);
        when(payoutService.getMyPayoutHistory(USER_ID, 0, 10)).thenReturn(page);

        var response = controller.getMyPayouts(0, 10);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(1, response.getBody().content().size());
        assertEquals("payout-1", response.getBody().content().get(0).id());
    }

    @Test
    void getMyPayoutRejectsMissingAuthentication() {
        ApiException exception = assertThrows(ApiException.class,
                () -> controller.getMyPayout("payout-1"));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        verifyNoInteractions(payoutService);
    }

    @Test
    void getPayoutPolicyReturnsDefaultMinimumAndNoStore() {
        authenticate(Role.PROVIDER);

        var response = controller.getPayoutPolicy();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("LKR", response.getBody().currency());
        assertEquals(
                new BigDecimal("5000.00"),
                response.getBody().minimumAmount());
        assertEquals("no-store", response.getHeaders().getCacheControl());

        verifyNoInteractions(payoutService);
    }

    @Test
    void getPayoutPolicyReturnsConfiguredMinimum() {
        authenticate(Role.PROVIDER);

        var customController = new ProviderPayoutController(
                payoutService,
                new PayoutProperties(new BigDecimal("7500.50")),
                payoutHistoryService,
                payoutStatementService,
                payoutStatementPdfService);

        var response = customController.getPayoutPolicy();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("LKR", response.getBody().currency());
        assertEquals(
                new BigDecimal("7500.50"),
                response.getBody().minimumAmount());
        assertEquals("no-store", response.getHeaders().getCacheControl());

        verifyNoInteractions(payoutService);
    }

    @Test
    void getPayoutPolicyRejectsMissingAuthentication() {
        ApiException exception = assertThrows(
                ApiException.class,
                () -> controller.getPayoutPolicy());

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());

        verifyNoInteractions(payoutService);
    }

    @Test
    void historyReturnsFilteredResponseForAuthenticatedProvider() {
        authenticate(Role.PROVIDER);

        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        var expected = new ProviderPayoutHistoryResponse(
                "LKR",
                new ProviderPayoutHistoryResponse.Summary(
                        new BigDecimal("0.00"), 0, 0, 0),
                List.of(),
                0, 10, 0, 0);

        when(payoutHistoryService.getHistory(
                USER_ID, "payout", PayoutStatus.PAID,
                from, to, 0, 10))
                .thenReturn(expected);

        var response = controller.getPayoutHistory(
                "payout", PayoutStatus.PAID,
                from, to, 0, 10);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(expected, response.getBody());
        assertEquals("no-store", response.getHeaders().getCacheControl());

        verify(payoutHistoryService).getHistory(
                USER_ID, "payout", PayoutStatus.PAID,
                from, to, 0, 10);

        verifyNoInteractions(payoutService);
    }

    @Test
    void historyRejectsMissingAuthentication() {
        ApiException exception = assertThrows(
                ApiException.class,
                () -> controller.getPayoutHistory(
                        null, null, null, null, 0, 10));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());

        verifyNoInteractions(payoutHistoryService, payoutService);
    }

    private void authenticate(Role role) {
        UserPrincipal principal = new UserPrincipal(
                USER_ID, "provider@example.com", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        principal.getAuthorities()));
    }

    private Payout payout(String id, String providerId) {
        Payout payout = new Payout(
                "request-1",
                providerId,
                new BigDecimal("5000.00"),
                "LKR");
        ReflectionTestUtils.setField(payout, "id", id);
        ReflectionTestUtils.setField(payout, "createdAt",
                Instant.parse("2026-11-19T10:00:00Z"));
        ReflectionTestUtils.setField(payout, "updatedAt",
                Instant.parse("2026-11-19T10:00:00Z"));
        return payout;
    }
}
