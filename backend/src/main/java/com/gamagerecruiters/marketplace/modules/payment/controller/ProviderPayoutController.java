package com.gamagerecruiters.marketplace.modules.payment.controller;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.payment.config.PayoutProperties;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.CreatePayoutRequest;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutPageResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutPolicyResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutHistoryResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.PayoutService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutHistoryService;

import jakarta.validation.Valid;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/provider/payouts")
@PreAuthorize("hasRole('PROVIDER')")
public class ProviderPayoutController {

    private final PayoutService payoutService;
    private final PayoutProperties payoutProperties;
    private final ProviderPayoutHistoryService payoutHistoryService;

    public ProviderPayoutController(
            PayoutService payoutService,
            PayoutProperties payoutProperties,
            ProviderPayoutHistoryService payoutHistoryService) {
        this.payoutService = payoutService;
        this.payoutProperties = payoutProperties;
        this.payoutHistoryService = payoutHistoryService;
    }

    /**
     * Returns the current policy for new manual payout requests.
     */
    @GetMapping("/policy")
    public ResponseEntity<PayoutPolicyResponse> getPayoutPolicy() {
        requireAuthenticatedUserId();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new PayoutPolicyResponse(
                        Payout.SUPPORTED_CURRENCY,
                        payoutProperties.getMinimumAmount()));
    }

    @PostMapping
    public ResponseEntity<ProviderPayoutResponse> requestPayout(
            @Valid @RequestBody CreatePayoutRequest request) {
        var payout = payoutService.requestPayout(
                requireAuthenticatedUserId(),
                request.requestKey(),
                request.amount());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayoutResponse.from(payout).toProviderView());
    }

    @GetMapping("/me")
    public ResponseEntity<PayoutPageResponse<ProviderPayoutResponse>> getMyPayouts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        var payouts = payoutService.getMyPayoutHistory(
                requireAuthenticatedUserId(), page, size);
        return ResponseEntity.ok(PayoutPageResponse.providerFrom(payouts));
    }

    /**
     * Returns filtered payout history and financial summaries for
     * the authenticated provider.
     *
     * Date filters apply to the payout request timestamp.
     * The start boundary is inclusive and the end boundary exclusive.
     */
    @GetMapping("/history")
    public ResponseEntity<ProviderPayoutHistoryResponse> getPayoutHistory(
            @RequestParam(name = "search", required = false)
            String search,
            @RequestParam(name = "status", required = false)
            PayoutStatus status,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant to,
            @RequestParam(name = "page", defaultValue = "0")
            int page,
            @RequestParam(name = "size", defaultValue = "10")
            int size) {

        var history = payoutHistoryService.getHistory(
                requireAuthenticatedUserId(),
                search,
                status,
                from,
                to,
                page,
                size);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(history);
    }

    @GetMapping("/{payoutId}")
    public ResponseEntity<ProviderPayoutResponse> getMyPayout(
            @PathVariable String payoutId) {
        var payout = payoutService.getMyPayout(
                requireAuthenticatedUserId(), payoutId);
        return ResponseEntity.ok(PayoutResponse.from(payout).toProviderView());
    }

    private static String requireAuthenticatedUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access payouts");
        }
        return userId.trim();
    }
}
