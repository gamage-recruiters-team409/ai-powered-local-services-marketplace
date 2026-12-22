package com.gamagerecruiters.marketplace.modules.admin.dto;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.AuditOutcome;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;

public record AdminAuditLogResponse(
        String id,
        String actorId,
        String actorName,
        Role actorRole,
        AdminAuditAction action,
        String targetUserId,
        String targetName,
        Role targetRole,
        Role fromRole,
        Role toRole,
        UserStatus fromStatus,
        UserStatus toStatus,
        String reason,
        AuditOutcome outcome,
        String failureCode,
        Instant createdAt,
        Instant completedAt,
        String correlationId,
        String relatedAuditLogId,
        AuditOutcome listingVisibilitySync) {

    public AdminAuditLogResponse(
            String id, String actorId, Role actorRole, AdminAuditAction action,
            String targetUserId, Role targetRole, Role fromRole, Role toRole,
            UserStatus fromStatus, UserStatus toStatus, String reason, AuditOutcome outcome,
            String failureCode, Instant createdAt, Instant completedAt, String correlationId,
            String relatedAuditLogId, AuditOutcome listingVisibilitySync) {
        this(id, actorId, null, actorRole, action, targetUserId, null, targetRole, fromRole, toRole,
                fromStatus, toStatus, reason, outcome, failureCode, createdAt, completedAt,
                correlationId, relatedAuditLogId, listingVisibilitySync);
    }

    public static AdminAuditLogResponse from(AdminAuditLog log) {
        return from(log, null, null);
    }

    public static AdminAuditLogResponse from(AdminAuditLog log, String actorName, String targetName) {
        return new AdminAuditLogResponse(
                log.getId(), log.getActorId(), actorName, log.getActorRole(), log.getAction(),
                log.getTargetUserId(), targetName, log.getTargetRole(), log.getFromRole(), log.getToRole(),
                log.getFromStatus(), log.getToStatus(),
                log.getReason(), log.getOutcome(), log.getFailureCode(), log.getCreatedAt(), log.getCompletedAt(),
                log.getCorrelationId(), log.getRelatedAuditLogId(),
                log.getListingVisibilitySync());
    }
}
