package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.util.List;
import java.util.Objects;

import org.springframework.data.domain.Page;

/**
 * Immutable paginated payout report exposed to administrative consumers.
 *
 * <p>
 * Pagination metadata represents the complete matching report population,
 * not only the records included in the current page.
 * </p>
 */
public record AdminPayoutReportResponse(
        List<AdminPayoutReportRow> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    public AdminPayoutReportResponse {
        content = List.copyOf(
                Objects.requireNonNull(content, "Report content is required"));
    }

    /**
     * Converts an internal Spring Data page into a stable reporting contract.
     */
    public static AdminPayoutReportResponse from(
            Page<AdminPayoutReportRow> result) {

        Objects.requireNonNull(result, "Report page is required");

        return new AdminPayoutReportResponse(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }
}