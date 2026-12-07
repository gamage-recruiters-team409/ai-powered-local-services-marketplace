package com.gamagerecruiters.marketplace.modules.admin.dto;

import java.time.Instant;
import java.util.List;

/**
 * Aggregated summary for the Super Admin Audit Log overview cards (WP09).
 */
public record AdminAuditLogSummaryResponse(
        CriticalMutationsSummary criticalMutations,
        LedgerHealthSummary ledgerHealth
) {
    public record CriticalMutationsSummary(
            boolean available,
            long count,
            List<String> actions
    ) {}

    public record LedgerHealthSummary(
            boolean available,
            String status,
            boolean appendOnly,
            long totalEvents,
            Instant oldestEventAt,
            Instant newestEventAt,
            boolean timestampsOrdered,
            long reconciliationEvents
    ) {}
}
