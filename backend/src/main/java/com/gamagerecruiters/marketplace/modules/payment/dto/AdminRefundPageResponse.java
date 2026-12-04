package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.util.List;

import org.springframework.data.domain.Page;

import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;

/**
 * Bounded administrative refund history with server-side pagination.
 */
public record AdminRefundPageResponse(
        List<AdminRefundResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        RefundSummary summary) {

    public record RefundSummary(
            long processingRefunds,
            long completedRefunds,
            long failedRefunds,
            long pendingRefunds,
            long reconciliationRequired) {
    }

    public static AdminRefundPageResponse from(
            Page<RefundOperation> refunds,
            RefundSummary summary) {

        return new AdminRefundPageResponse(
                refunds.getContent()
                        .stream()
                        .map(AdminRefundResponse::from)
                        .toList(),
                refunds.getNumber(),
                refunds.getSize(),
                refunds.getTotalElements(),
                refunds.getTotalPages(),
                summary);
    }
}