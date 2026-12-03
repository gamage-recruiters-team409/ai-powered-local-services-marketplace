package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Paginated administrative transaction report.
 *
 * The reporting interval is inclusive of from and exclusive of to.
 * Page numbering is zero-based.
 */
public record AdminTransactionReportResponse(
        Instant from,
        Instant to,
        AdminTransactionReportSummary summary,
        List<AdminTransactionReportRow> rows,
        int page,
        int size,
        long totalElements,
        long totalPages) {

    public AdminTransactionReportResponse {
        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");
        Objects.requireNonNull(summary, "Report summary is required");

        rows = List.copyOf(rows);
    }
}