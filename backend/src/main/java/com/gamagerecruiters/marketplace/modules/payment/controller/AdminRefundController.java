package com.gamagerecruiters.marketplace.modules.payment.controller;

import java.time.Instant;
import java.util.Objects;

import org.springframework.format.annotation.DateTimeFormat;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundPageResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminRefundRetrievalService;

/**
 * Secure read-only refund management endpoints for authorized administrators.
 *
 * Refund execution and reconciliation remain within the existing
 * financial lifecycle services.
 */
@RestController
@RequestMapping("/api/v1/admin/refunds")
public class AdminRefundController {

    private final AdminRefundRetrievalService refundService;

    public AdminRefundController(
            AdminRefundRetrievalService refundService) {

        this.refundService = Objects.requireNonNull(refundService);
    }

    /**
     * Retrieves paginated refund operations with optional status filtering.
     */
    @GetMapping
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'FINANCE_ADMIN')")
    public ResponseEntity<AdminRefundPageResponse> getRefunds(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        RefundStatus refundStatus = parseStatus(status);

        if (page < 0 || size < 1 || size > 100
                || (long) page * size > 100_000L) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PAGINATION",
                    "Invalid refund pagination");
        }

        if (search != null && search.length() > 128) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_SEARCH",
                    "Search reference must not exceed 128 characters");
        }

        if (from != null && to != null && !from.isBefore(to)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REPORTING_INTERVAL",
                    "Start date must precede end date");
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(refundService.getRefunds(
                        refundStatus,
                        search,
                        from,
                        to,
                        page,
                        size));
    }

    /**
     * Retrieves details of an individual refund operation.
     */
    @GetMapping("/{refundId}")
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'FINANCE_ADMIN')")
    public ResponseEntity<AdminRefundResponse> getRefundDetails(
            @PathVariable String refundId) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(refundService.getRefundDetails(refundId));
    }

    /**
     * Accepts only supported persisted refund statuses.
     */
    private static RefundStatus parseStatus(String status) {

        if (status == null || status.isBlank()) {
            return null;
        }

        try {
            return RefundStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_STATUS",
                    "Unsupported refund status");
        }
    }
}