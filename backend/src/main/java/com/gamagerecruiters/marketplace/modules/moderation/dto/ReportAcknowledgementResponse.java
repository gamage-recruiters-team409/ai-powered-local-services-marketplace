package com.gamagerecruiters.marketplace.modules.moderation.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;

/**
 * Reporter-facing acknowledgement returned by POST /api/v1/reports (F2). A CUSTOMER or PROVIDER who reports content is
 * told only that their report was received — the report id, its status and when it was created. The privileged
 * investigation view ({@link ModerationCaseDetailResponse} — AI signals, target identifiers, content excerpts,
 * previous-infraction counts) is never exposed through this endpoint; it is restricted to the authorized moderator
 * read endpoints.
 *
 * @param reportId  the created moderation case id (the reporter's reference for this report)
 * @param status    the case status at creation (always PENDING)
 * @param createdAt when the report was received
 */
public record ReportAcknowledgementResponse(
        String reportId,
        CaseStatus status,
        Instant createdAt
) {
    public static ReportAcknowledgementResponse of(String reportId, CaseStatus status, Instant createdAt) {
        return new ReportAcknowledgementResponse(reportId, status, createdAt);
    }
}
