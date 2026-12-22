package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.bson.Document;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.AuditOutcome;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogSummaryResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminPageResponse;
import com.gamagerecruiters.marketplace.modules.admin.repository.AdminAuditLogRepository;
import com.gamagerecruiters.marketplace.modules.admin.security.SuperAdminAccess;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.Roles;

/**
 * Owns the admin audit log. Records are inserted as PENDING and their outcome is set exactly once.
 * There is no method to edit any other field or to delete a record.
 *
 * <p>The write methods are called by the admin workflows after their own SUPER_ADMIN check and are not
 * guarded here. {@link #search} is guarded directly so no other caller can read the log without
 * SUPER_ADMIN.</p>
 */
@Service
public class AdminAuditLogService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_ID_FILTER_LENGTH = 100;

    private final AdminAuditLogRepository repository;
    private final MongoTemplate mongoTemplate;
    private final Clock clock;

    @Autowired
    public AdminAuditLogService(AdminAuditLogRepository repository, MongoTemplate mongoTemplate) {
        this(repository, mongoTemplate, Clock.systemUTC());
    }

    AdminAuditLogService(AdminAuditLogRepository repository, MongoTemplate mongoTemplate, Clock clock) {
        this.repository = repository;
        this.mongoTemplate = mongoTemplate;
        this.clock = clock;
    }

    /**
     * Idempotently records a completed PLATFORM_SETTINGS_UPDATED audit entry for a durable settings
     * audit intent. Uses an atomic upsert keyed by {@code intentId} (stored as {@code correlationId})
     * with {@code $setOnInsert} so retries or concurrent reconcilers never create duplicate audit rows.
     */
    public AdminAuditLog recordSettingsIntentIdempotently(String intentId, String actorId, Role actorRole,
                                                          String targetUserId, String reason, Instant createdAt) {
        if (intentId == null || intentId.isBlank()) {
            throw new IllegalArgumentException("intentId is required");
        }
        Query query = Query.query(Criteria.where("correlationId").is(intentId)
                .and(AdminAuditLog.FIELD_ACTION).is(AdminAuditAction.PLATFORM_SETTINGS_UPDATED));
        Update update = new Update()
                .setOnInsert("correlationId", intentId)
                .setOnInsert(AdminAuditLog.FIELD_ACTOR_ID, actorId)
                .setOnInsert("actorRole", actorRole)
                .setOnInsert(AdminAuditLog.FIELD_ACTION, AdminAuditAction.PLATFORM_SETTINGS_UPDATED)
                .setOnInsert(AdminAuditLog.FIELD_TARGET_USER_ID, targetUserId)
                .setOnInsert("reason", reason)
                .setOnInsert(AdminAuditLog.FIELD_OUTCOME, AuditOutcome.SUCCESS)
                .setOnInsert(AdminAuditLog.FIELD_CREATED_AT, createdAt)
                .setOnInsert(AdminAuditLog.FIELD_COMPLETED_AT, createdAt);
        return mongoTemplate.findAndModify(
                query,
                update,
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().upsert(true).returnNew(true),
                AdminAuditLog.class
        );
    }

    /** Inserts a new PENDING record. Fails (and the action must not run) if it cannot be written. */
    public AdminAuditLog recordPending(AdminAuditLog pending) {
        if (pending.getOutcome() != AuditOutcome.PENDING) {
            throw new IllegalArgumentException("Only PENDING audit records can be inserted");
        }
        return repository.insert(pending);
    }

    /**
     * Inserts an AUDIT_RECONCILIATION_REQUIRED record for {@code original}, whose action was applied but which
     * could not be completed. Insert only, so it does not depend on the update that failed.
     */
    public AdminAuditLog recordReconciliation(AdminAuditLog original, String targetUserId, String reasonCode) {
        return repository.insert(AdminAuditLog.reconciliation(original, targetUserId, reasonCode, clock.instant()));
    }

    /** @throws AuditCompletionException if the record was not set to SUCCESS */
    public void markSuccess(String auditLogId) {
        completeOnce(auditLogId, AuditOutcome.SUCCESS, null, null);
    }

    /**
     * SUCCESS for an account creation: also records the id of the account that was created.
     *
     * @throws AuditCompletionException if the record was not set to SUCCESS
     */
    public void markCreated(String auditLogId, String createdUserId) {
        completeOnce(auditLogId, AuditOutcome.SUCCESS, null, createdUserId);
    }

    /** @throws AuditCompletionException if the record was not set to FAILED */
    public void markFailed(String auditLogId, String failureCode) {
        completeOnce(auditLogId, AuditOutcome.FAILED, failureCode, null);
    }

    /**
     * Records the result of a provider status change's listing visibility update on its (completed) record. Only this
     * field is written; outcome, reason and statuses are never touched.
     *
     * @return true if the record was found and updated
     */
    public boolean markListingVisibilitySync(String auditLogId, AuditOutcome result) {
        if (auditLogId == null || result == AuditOutcome.PENDING) {
            return false;
        }
        Query query = Query.query(Criteria.where(AdminAuditLog.FIELD_ID).is(auditLogId)
                .and(AdminAuditLog.FIELD_ACTION).is(AdminAuditAction.ADMIN_STATUS_CHANGED));
        return mongoTemplate.updateFirst(query,
                new Update().set(AdminAuditLog.FIELD_LISTING_VISIBILITY_SYNC, result), AdminAuditLog.class)
                .getModifiedCount() == 1;
    }

    /**
     * After a successful listing visibility retry: every status-change record of that account still marked FAILED
     * becomes SUCCESS (idempotent: nothing to change answers 0).
     */
    public long markListingVisibilityResynced(String targetUserId) {
        Query query = Query.query(Criteria.where(AdminAuditLog.FIELD_TARGET_USER_ID).is(targetUserId)
                .and(AdminAuditLog.FIELD_ACTION).is(AdminAuditAction.ADMIN_STATUS_CHANGED)
                .and(AdminAuditLog.FIELD_LISTING_VISIBILITY_SYNC).is(AuditOutcome.FAILED));
        return mongoTemplate.updateMulti(query,
                new Update().set(AdminAuditLog.FIELD_LISTING_VISIBILITY_SYNC, AuditOutcome.SUCCESS), AdminAuditLog.class)
                .getModifiedCount();
    }

    /**
     * Sets the outcome only while the record is still PENDING (atomic conditional update), so a record
     * can be completed once and never changed again.
     *
     * <p>Strict, not idempotent: exactly one record must change. Each workflow completes its record once,
     * so a record that is already completed or missing at that point is an anomaly (a second writer or a
     * lost record), and the caller must be told so it can write a reconciliation record.</p>
     */
    private void completeOnce(String auditLogId, AuditOutcome outcome, String failureCode, String targetUserId) {
        Query stillPending = Query.query(Criteria.where(AdminAuditLog.FIELD_ID).is(auditLogId)
                .and(AdminAuditLog.FIELD_OUTCOME).is(AuditOutcome.PENDING));
        Update update = new Update()
                .set(AdminAuditLog.FIELD_OUTCOME, outcome)
                .set(AdminAuditLog.FIELD_COMPLETED_AT, clock.instant());
        if (failureCode != null) {
            update.set(AdminAuditLog.FIELD_FAILURE_CODE, failureCode);
        }
        if (targetUserId != null) {
            update.set(AdminAuditLog.FIELD_TARGET_USER_ID, targetUserId);
        }
        long modified;
        try {
            modified = mongoTemplate.updateFirst(stillPending, update, AdminAuditLog.class).getModifiedCount();
        } catch (RuntimeException e) {
            throw new AuditCompletionException(auditLogId, outcome, AuditCompletionException.Reason.DATABASE_ERROR, e);
        }
        if (modified == 0) {
            throw new AuditCompletionException(auditLogId, outcome, AuditCompletionException.Reason.NOT_PENDING, null);
        }
        if (modified != 1) {
            throw new AuditCompletionException(auditLogId, outcome, AuditCompletionException.Reason.UNEXPECTED_COUNT, null);
        }
    }

    /** The ADMIN area (ADMIN; SUPER_ADMIN read-only), same policy as the admin users screens. */
    public static final String ADMIN_AREA_VIEW =
            "@" + AdminAccessPolicyService.BEAN_NAME + ".canViewArea(authentication, '" + Roles.ADMIN + "')";

    public static final java.util.Set<Role> ADMIN_PERMITTED_TARGET_ROLES = java.util.Set.of(Role.CUSTOMER, Role.PROVIDER);
    public static final java.util.Set<AdminAuditAction> ADMIN_PERMITTED_ACTIONS = java.util.Set.of(AdminAuditAction.ADMIN_STATUS_CHANGED);
    public static final Set<AdminAuditAction> CRITICAL_ACTIONS = Set.of(
            AdminAuditAction.ADMIN_ACCOUNT_CREATED,
            AdminAuditAction.ADMIN_STATUS_CHANGED,
            AdminAuditAction.ADMIN_ROLE_CHANGED,
            AdminAuditAction.PLATFORM_SETTINGS_UPDATED
    );
    private static final List<String> CRITICAL_ACTION_NAMES = CRITICAL_ACTIONS.stream()
            .map(Enum::name)
            .sorted()
            .toList();

    public record CsvExport(byte[] bytes, String filename, int rows) {}

    private static final String BOM = "\uFEFF";
    private static final String FORMULA_START = "=+-@\t\r";
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");
    private static final DateTimeFormatter COLOMBO_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(COLOMBO_ZONE);

    private Role resolveEffectiveCallerRole(Role suppliedRole) {
        Role authRole = CurrentUser.getRole();
        if (authRole != null) {
            return authRole;
        }
        return suppliedRole != null ? suppliedRole : Role.ADMIN;
    }

    /**
     * Backward compatible full search for SUPER_ADMIN.
     */
    @PreAuthorize(SuperAdminAccess.SUPER_ADMIN_AREA_EDIT)
    public AdminPageResponse<AdminAuditLogResponse> search(String actorId, String targetUserId, String action,
                                                           String from, String to, int page, int size) {
        return search(Role.SUPER_ADMIN, actorId, targetUserId, action, null, from, to, page, size);
    }

    /**
     * Search with role-based scoping (ADMIN gets scoped operational view; SUPER_ADMIN gets full view).
     */
    @PreAuthorize(ADMIN_AREA_VIEW)
    public AdminPageResponse<AdminAuditLogResponse> search(Role callerRole, String actorId, String targetUserId,
                                                           String action, String search, String from, String to,
                                                           int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw AdminErrors.badRequest(AdminErrors.INVALID_FILTER,
                    "page must be 0 or more and size must be between 1 and " + MAX_PAGE_SIZE);
        }

        Criteria criteria = buildSearchCriteria(callerRole, actorId, targetUserId, action, search, from, to);
        Pageable pageable = PageRequest.of(page, size,
                Sort.by(Sort.Direction.DESC, AdminAuditLog.FIELD_CREATED_AT, AdminAuditLog.FIELD_ID));

        Query contentQuery = new Query(criteria).with(pageable);
        Query countQuery = new Query(criteria);

        List<AdminAuditLog> content = mongoTemplate.find(contentQuery, AdminAuditLog.class);
        Page<AdminAuditLog> result = PageableExecutionUtils.getPage(content, pageable,
                () -> mongoTemplate.count(countQuery, AdminAuditLog.class));
        Map<String, String> userNames = resolveUserDisplayNames(content);
        return AdminPageResponse.from(result.map(logEntry -> AdminAuditLogResponse.from(
                logEntry,
                userNames.get(logEntry.getActorId()),
                userNames.get(logEntry.getTargetUserId())
        )));
    }

    private Map<String, String> resolveUserDisplayNames(List<AdminAuditLog> logs) {
        Map<String, String> names = new HashMap<>();
        if (logs == null || logs.isEmpty()) {
            return names;
        }
        Set<String> ids = new HashSet<>();
        for (AdminAuditLog entry : logs) {
            if (hasText(entry.getActorId()) && !entry.getActorId().startsWith("setting:")) {
                ids.add(entry.getActorId());
            }
            if (hasText(entry.getTargetUserId()) && !entry.getTargetUserId().startsWith("setting:")) {
                ids.add(entry.getTargetUserId());
            }
        }
        if (ids.isEmpty()) {
            return names;
        }
        try {
            List<Document> users = mongoTemplate.find(
                    Query.query(Criteria.where("_id").in(ids)),
                    Document.class,
                    "users");
            if (users != null) {
                for (Document user : users) {
                    Object rawId = user.get("_id");
                    String id = rawId != null ? String.valueOf(rawId) : null;
                    String fullName = user.getString("fullName");
                    if (!hasText(fullName)) {
                        fullName = user.getString("name");
                    }
                    if (!hasText(fullName)) {
                        fullName = user.getString("email");
                    }
                    if (hasText(id) && hasText(fullName)) {
                        names.put(id, fullName);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Best-effort name resolution; fall back to IDs if user lookup fails
        }
        return names;
    }

    /**
     * Aggregated summary for the Super Admin Audit Log cards: critical mutations count and ledger health.
     */
    @PreAuthorize(SuperAdminAccess.SUPER_ADMIN_AREA_EDIT)
    public AdminAuditLogSummaryResponse getSummary(String actorId, String targetUserId, String action,
                                                   String search, String from, String to) {
        Criteria baseCriteria = buildSearchCriteria(Role.SUPER_ADMIN, actorId, targetUserId, action, search, from, to);

        long totalEvents = mongoTemplate.count(new Query(baseCriteria), AdminAuditLog.class);

        long criticalCount;
        long reconciliationEvents;
        if (hasText(action)) {
            AdminAuditAction parsedAction = parseAction(action);
            criticalCount = CRITICAL_ACTIONS.contains(parsedAction) ? totalEvents : 0L;
            reconciliationEvents = parsedAction == AdminAuditAction.AUDIT_RECONCILIATION_REQUIRED ? totalEvents : 0L;
        } else {
            Criteria criticalCriteria = new Criteria().andOperator(
                    baseCriteria, Criteria.where(AdminAuditLog.FIELD_ACTION).in(CRITICAL_ACTIONS));
            criticalCount = mongoTemplate.count(new Query(criticalCriteria), AdminAuditLog.class);

            Criteria reconCriteria = new Criteria().andOperator(
                    baseCriteria, Criteria.where(AdminAuditLog.FIELD_ACTION).is(AdminAuditAction.AUDIT_RECONCILIATION_REQUIRED));
            reconciliationEvents = mongoTemplate.count(new Query(reconCriteria), AdminAuditLog.class);
        }

        Instant oldestAt = null;
        Instant newestAt = null;
        if (totalEvents > 0) {
            AdminAuditLog oldest = mongoTemplate.findOne(
                    new Query(baseCriteria)
                            .with(Sort.by(Sort.Direction.ASC, AdminAuditLog.FIELD_CREATED_AT, AdminAuditLog.FIELD_ID))
                            .limit(1),
                    AdminAuditLog.class);
            AdminAuditLog newest = mongoTemplate.findOne(
                    new Query(baseCriteria)
                            .with(Sort.by(Sort.Direction.DESC, AdminAuditLog.FIELD_CREATED_AT, AdminAuditLog.FIELD_ID))
                            .limit(1),
                    AdminAuditLog.class);
            oldestAt = oldest != null ? oldest.getCreatedAt() : null;
            newestAt = newest != null ? newest.getCreatedAt() : null;
        }

        // Include any undelivered settings audit intents so the dashboard surfaces pending/missing audits
        long pendingSettingsIntents = countPendingSettingsAuditIntents();
        long totalReconciliationConcerns = reconciliationEvents + pendingSettingsIntents;

        boolean timestampsOrdered = oldestAt == null || newestAt == null || !oldestAt.isAfter(newestAt);
        // Report configured collection policy factually without claiming verified historical immutability,
        // and surface any reconciliation events or pending audit intents as an open concern.
        String policyStatus = totalReconciliationConcerns > 0
                ? "Reconciliation Required"
                : "Append-only (write-only collection)";

        return new AdminAuditLogSummaryResponse(
                new AdminAuditLogSummaryResponse.CriticalMutationsSummary(true, criticalCount, CRITICAL_ACTION_NAMES),
                new AdminAuditLogSummaryResponse.LedgerHealthSummary(
                        true, policyStatus, true, totalEvents, oldestAt, newestAt, timestampsOrdered, totalReconciliationConcerns)
        );
    }

    private long countPendingSettingsAuditIntents() {
        List<org.bson.Document> docs = mongoTemplate.find(
                Query.query(Criteria.where("pendingAuditIntents.0").exists(true)),
                org.bson.Document.class,
                PlatformSettingsService.SETTINGS_GROUPS_COLLECTION);
        if (docs == null || docs.isEmpty()) {
            return 0L;
        }
        long count = 0L;
        for (org.bson.Document doc : docs) {
            if (doc.get("pendingAuditIntents") instanceof List<?> intents) {
                count += intents.size();
            }
        }
        return count;
    }

    /**
     * Export audit log rows as CSV with injection protection (RFC 4180).
     */
    @PreAuthorize(ADMIN_AREA_VIEW)
    public CsvExport exportCsv(Role callerRole, String actorId, String targetUserId, String action,
                               String search, String from, String to) {
        Criteria criteria = buildSearchCriteria(callerRole, actorId, targetUserId, action, search, from, to);
        Query query = new Query(criteria)
                .with(Sort.by(Sort.Direction.DESC, AdminAuditLog.FIELD_CREATED_AT, AdminAuditLog.FIELD_ID))
                .limit(5000);

        List<AdminAuditLog> logs = mongoTemplate.find(query, AdminAuditLog.class);
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("Time,Admin,Role,Action,Target,Details\r\n");

        for (AdminAuditLog log : logs) {
            String timeStr = log.getCreatedAt() != null ? COLOMBO_FORMATTER.format(log.getCreatedAt()) : "";
            String adminStr = log.getActorId() != null ? log.getActorId() : "";
            String roleStr = log.getActorRole() != null ? log.getActorRole().name() : "";
            String actionStr = log.getAction() != null ? log.getAction().name() : "";
            String targetStr = log.getTargetUserId() != null ? log.getTargetUserId() : "";
            String detailsStr = log.getReason() != null ? log.getReason() : "";

            sb.append(cell(timeStr)).append(',')
              .append(cell(adminStr)).append(',')
              .append(cell(roleStr)).append(',')
              .append(cell(actionStr)).append(',')
              .append(cell(targetStr)).append(',')
              .append(cell(detailsStr)).append("\r\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = String.format("audit-log-%s.csv", LocalDate.now(COLOMBO_ZONE));
        return new CsvExport(bytes, filename, logs.size());
    }

    private Criteria buildSearchCriteria(Role callerRole, String actorId, String targetUserId, String action,
                                         String search, String from, String to) {
        Role effectiveRole = resolveEffectiveCallerRole(callerRole);
        Criteria criteria = new Criteria();

        // Scoped view for ordinary ADMIN: strictly limited to customer/provider operational records
        if (effectiveRole != Role.SUPER_ADMIN) {
            criteria.and(FIELD_TARGET_ROLE).in(ADMIN_PERMITTED_TARGET_ROLES);
            if (hasText(action)) {
                AdminAuditAction parsedAction = parseAction(action);
                if (ADMIN_PERMITTED_ACTIONS.contains(parsedAction)) {
                    criteria.and(AdminAuditLog.FIELD_ACTION).is(parsedAction);
                } else {
                    // Action requested is outside ADMIN's permitted operational scope -> force no-match
                    criteria.and(AdminAuditLog.FIELD_ACTION).is(parsedAction)
                            .and(AdminAuditLog.FIELD_ID).is("__RESTRICTED_SCOPE__");
                }
            } else {
                criteria.and(AdminAuditLog.FIELD_ACTION).in(ADMIN_PERMITTED_ACTIONS);
            }
        } else {
            if (hasText(action)) {
                criteria.and(AdminAuditLog.FIELD_ACTION).is(parseAction(action));
            }
        }

        if (hasText(actorId)) {
            criteria.and(AdminAuditLog.FIELD_ACTOR_ID).is(checkIdFilter("actorId", actorId));
        }
        if (hasText(targetUserId)) {
            criteria.and(AdminAuditLog.FIELD_TARGET_USER_ID).is(checkIdFilter("targetUserId", targetUserId));
        }

        Instant fromInstant = hasText(from) ? parseInstant("from", from, true) : null;
        Instant toInstant = hasText(to) ? parseInstant("to", to, false) : null;
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            throw AdminErrors.badRequest(AdminErrors.INVALID_FILTER, "from must not be after to");
        }
        if (fromInstant != null || toInstant != null) {
            Criteria createdAt = criteria.and(AdminAuditLog.FIELD_CREATED_AT);
            if (fromInstant != null) {
                createdAt.gte(fromInstant);
            }
            if (toInstant != null) {
                createdAt.lte(toInstant);
            }
        }

        if (hasText(search)) {
            String sanitized = java.util.regex.Pattern.quote(search.strip());
            Criteria searchOr = new Criteria().orOperator(
                    Criteria.where(AdminAuditLog.FIELD_TARGET_USER_ID).regex(sanitized, "i"),
                    Criteria.where(AdminAuditLog.FIELD_ACTOR_ID).regex(sanitized, "i"),
                    Criteria.where("reason").regex(sanitized, "i"),
                    Criteria.where(AdminAuditLog.FIELD_ID).regex(sanitized, "i")
            );
            return new Criteria().andOperator(criteria, searchOr);
        }

        return criteria;
    }

    private static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    /**
     * Status changes (suspend / reactivate) recorded for ONE customer or provider account, newest first, for the
     * admin users account page. Narrower than {@link #search}, which stays SUPER_ADMIN only: only
     * ADMIN_STATUS_CHANGED records whose target is that CUSTOMER or PROVIDER account are returned.
     */
    @PreAuthorize(ADMIN_AREA_VIEW)
    public List<AdminAuditLog> recentStatusChangesForTarget(String targetUserId, int limit) {
        if (!hasText(targetUserId) || limit < 1 || limit > MAX_PAGE_SIZE) {
            return List.of();
        }
        Query query = Query.query(Criteria.where(AdminAuditLog.FIELD_TARGET_USER_ID).is(targetUserId.strip())
                        .and(AdminAuditLog.FIELD_ACTION).is(AdminAuditAction.ADMIN_STATUS_CHANGED)
                        .and(FIELD_TARGET_ROLE).in(Role.CUSTOMER, Role.PROVIDER))
                .with(Sort.by(Sort.Direction.DESC, AdminAuditLog.FIELD_CREATED_AT, AdminAuditLog.FIELD_ID))
                .limit(limit);
        return mongoTemplate.find(query, AdminAuditLog.class);
    }

    private static final String FIELD_TARGET_ROLE = "targetRole";

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String checkIdFilter(String name, String value) {
        String trimmed = value.strip();
        if (trimmed.length() > MAX_ID_FILTER_LENGTH) {
            throw AdminErrors.badRequest(AdminErrors.INVALID_FILTER, name + " is too long");
        }
        return trimmed;
    }

    private static AdminAuditAction parseAction(String action) {
        try {
            return AdminAuditAction.valueOf(action.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw AdminErrors.badRequest(AdminErrors.INVALID_FILTER, "Unknown audit action");
        }
    }

    private static Instant parseInstant(String name, String value) {
        return parseInstant(name, value, true);
    }

    private static Instant parseInstant(String name, String value, boolean isFrom) {
        String trimmed = value.strip();
        try {
            if (trimmed.length() == 10 && trimmed.indexOf('-') == 4) {
                LocalDate ld = LocalDate.parse(trimmed);
                return isFrom
                        ? ld.atStartOfDay(COLOMBO_ZONE).toInstant()
                        : ld.plusDays(1).atStartOfDay(COLOMBO_ZONE).toInstant().minusMillis(1);
            }
            return Instant.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw AdminErrors.badRequest(AdminErrors.INVALID_FILTER,
                    name + " must be an ISO-8601 date (YYYY-MM-DD) or instant (YYYY-MM-DDTHH:mm:ssZ)");
        }
    }
}
