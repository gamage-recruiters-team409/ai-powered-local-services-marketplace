package com.gamagerecruiters.marketplace.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.AuditOutcome;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogSummaryResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminPageResponse;
import com.gamagerecruiters.marketplace.modules.admin.repository.AdminAuditLogRepository;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.mongodb.client.result.UpdateResult;

@ExtendWith(MockitoExtension.class)
class AdminAuditLogServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-12T08:00:00Z");

    @Mock
    private AdminAuditLogRepository repository;
    @Mock
    private MongoTemplate mongoTemplate;

    private AdminAuditLogService service;

    @BeforeEach
    void setUp() {
        service = new AdminAuditLogService(repository, mongoTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static AdminAuditLog pending() {
        return AdminAuditLog.pending("corr-1", "super-1", Role.SUPER_ADMIN, AdminAuditAction.ADMIN_STATUS_CHANGED,
                "admin-7", Role.ADMIN, UserStatus.ACTIVE, UserStatus.SUSPENDED, "Repeated violations", NOW);
    }

    private static void authenticateAs(Role role) {
        UserPrincipal principal = new UserPrincipal("user-" + role, role + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private static void assertInvalidFilter(Throwable thrown) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        assertThat(((ApiException) thrown).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ApiException) thrown).getErrorCode()).isEqualTo(AdminErrors.INVALID_FILTER);
    }

    @Test
    @DisplayName("recordPending inserts (never upserts) a PENDING record")
    void recordPendingInserts() {
        AdminAuditLog log = pending();
        when(repository.insert(log)).thenReturn(log);

        assertThat(service.recordPending(log)).isSameAs(log);
        verify(repository).insert(log);
    }

    @Test
    @DisplayName("markFailed updates only a record that is still PENDING and stores the failure code")
    void markFailedIsConditional() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        service.markFailed("audit-1", "ACCESS_DENIED");

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(query.capture(), update.capture(), eq(AdminAuditLog.class));
        Document filter = query.getValue().getQueryObject();
        assertThat(filter.get("_id")).isEqualTo("audit-1");
        assertThat(filter.get("outcome")).isEqualTo(AuditOutcome.PENDING);
        Document set = (Document) update.getValue().getUpdateObject().get("$set");
        assertThat(set.get("outcome")).isEqualTo(AuditOutcome.FAILED);
        assertThat(set.get("failureCode")).isEqualTo("ACCESS_DENIED");
        assertThat(set.get("completedAt")).isEqualTo(NOW);
        assertThat(set.keySet()).containsExactlyInAnyOrder("outcome", "failureCode", "completedAt");
    }

    @Test
    @DisplayName("markSuccess sets only outcome and completedAt")
    void markSuccessSetsOnlyOutcome() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        service.markSuccess("audit-1");

        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(Query.class), update.capture(), eq(AdminAuditLog.class));
        Document set = (Document) update.getValue().getUpdateObject().get("$set");
        assertThat(set.keySet()).containsExactlyInAnyOrder("outcome", "completedAt");
        assertThat(set.get("outcome")).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(set.get("completedAt")).isEqualTo(NOW);
    }

    @Test
    @DisplayName("markCreated sets outcome, completedAt, and targetUserId")
    void markCreatedSetsCreatedUserId() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        service.markCreated("audit-1", "new-admin-1");

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(query.capture(), update.capture(), eq(AdminAuditLog.class));
        assertThat(query.getValue().getQueryObject().get("outcome")).isEqualTo(AuditOutcome.PENDING);
        Document set = (Document) update.getValue().getUpdateObject().get("$set");
        assertThat(set.keySet()).containsExactlyInAnyOrder("outcome", "completedAt", "targetUserId");
        assertThat(set.get("outcome")).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(set.get("targetUserId")).isEqualTo("new-admin-1");
    }

    @Test
    @DisplayName("search: applies every filter, newest first, and maps to DTOs")
    void searchAppliesFilters() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of(pending()));

        AdminPageResponse<AdminAuditLogResponse> result = service.search("super-1", "admin-7", "admin_status_changed",
                "2026-11-01T00:00:00Z", "2026-11-30T00:00:00Z", 0, 20);

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).reason()).isEqualTo("Repeated violations");

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(query.capture(), eq(AdminAuditLog.class));
        Document filter = query.getValue().getQueryObject();
        assertThat(filter.get("actorId")).isEqualTo("super-1");
        assertThat(filter.get("targetUserId")).isEqualTo("admin-7");
        assertThat(filter.get("action")).isEqualTo(AdminAuditAction.ADMIN_STATUS_CHANGED);
        Document createdAt = (Document) filter.get("createdAt");
        assertThat(createdAt.get("$gte")).isEqualTo(Instant.parse("2026-11-01T00:00:00Z"));
        assertThat(createdAt.get("$lte")).isEqualTo(Instant.parse("2026-11-30T00:00:00Z"));
        assertThat(query.getValue().getSortObject().get("createdAt")).isEqualTo(-1);
        assertThat(query.getValue().getSortObject().get("_id")).isEqualTo(-1);
    }

    @Test
    @DisplayName("search: invalid action, date, date range or paging -> 400 INVALID_FILTER, no query")
    void searchRejectsInvalidFilters() {
        assertInvalidFilter(catchThrowable(() -> service.search(null, null, "DELETE_ALL", null, null, 0, 20)));
        assertInvalidFilter(catchThrowable(() -> service.search(null, null, null, "yesterday", null, 0, 20)));
        assertInvalidFilter(catchThrowable(() -> service.search(null, null, null,
                "2026-11-30T00:00:00Z", "2026-11-01T00:00:00Z", 0, 20)));
        assertInvalidFilter(catchThrowable(() -> service.search(null, null, null, null, null, -1, 20)));
        assertInvalidFilter(catchThrowable(() -> service.search(null, null, null, null, null, 0, 101)));
        assertInvalidFilter(catchThrowable(() -> service.search("x".repeat(101), null, null, null, null, 0, 20)));
        verify(mongoTemplate, never()).find(any(Query.class), eq(AdminAuditLog.class));
    }

    // ---------- Completion error handling ----------

    private static AuditCompletionException completionError(Throwable thrown) {
        assertThat(thrown).isInstanceOf(AuditCompletionException.class);
        return (AuditCompletionException) thrown;
    }

    @Test
    @DisplayName("Completion: modifiedCount 0 (already completed or missing) -> AuditCompletionException NOT_PENDING")
    void completionNotPendingIsReported() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        AuditCompletionException error = completionError(catchThrowable(() -> service.markCreated("audit-1", "new-1")));

        assertThat(error.getReason()).isEqualTo(AuditCompletionException.Reason.NOT_PENDING);
        assertThat(error.getAuditLogId()).isEqualTo("audit-1");
        assertThat(error.getAttemptedOutcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(completionError(catchThrowable(() -> service.markSuccess("audit-1"))).getReason())
                .isEqualTo(AuditCompletionException.Reason.NOT_PENDING);
        assertThat(completionError(catchThrowable(() -> service.markFailed("audit-1", "X"))).getAttemptedOutcome())
                .isEqualTo(AuditOutcome.FAILED);
    }

    @Test
    @DisplayName("Completion: a count other than 0 or 1 -> AuditCompletionException UNEXPECTED_COUNT")
    void completionUnexpectedCountIsReported() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.acknowledged(2, 2L, null));

        assertThat(completionError(catchThrowable(() -> service.markSuccess("audit-1"))).getReason())
                .isEqualTo(AuditCompletionException.Reason.UNEXPECTED_COUNT);
    }

    @Test
    @DisplayName("Completion: a database exception -> AuditCompletionException DATABASE_ERROR, cause kept, message has ids only")
    void completionDatabaseErrorIsReported() {
        RuntimeException dbDown = new org.springframework.dao.DataAccessResourceFailureException("host-a:27017 timed out");
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class))).thenThrow(dbDown);

        AuditCompletionException error = completionError(catchThrowable(() -> service.markCreated("audit-1", "new-1")));

        assertThat(error.getReason()).isEqualTo(AuditCompletionException.Reason.DATABASE_ERROR);
        assertThat(error.getCause()).isSameAs(dbDown);
        assertThat(error.getMessage()).contains("audit-1").doesNotContain("host-a");
    }

    @Test
    @DisplayName("Completion: an unacknowledged write (count unknown) -> DATABASE_ERROR, never treated as success")
    void completionUnacknowledgedIsReported() {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class)))
                .thenReturn(UpdateResult.unacknowledged());

        assertThat(completionError(catchThrowable(() -> service.markSuccess("audit-1"))).getReason())
                .isEqualTo(AuditCompletionException.Reason.DATABASE_ERROR);
    }

    @Test
    @DisplayName("recordReconciliation inserts (never updates) a complete record: ids, roles, statuses and the reason code only")
    void recordReconciliationInserts() {
        AdminAuditLog original = pending();
        ReflectionTestUtils.setField(original, "id", "audit-1");
        when(repository.insert(any(AdminAuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminAuditLog record = service.recordReconciliation(original, "admin-7", "AUDIT_COMPLETION_FAILED");

        verify(repository).insert(record);
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(AdminAuditLog.class));
        assertThat(record.getAction()).isEqualTo(AdminAuditAction.AUDIT_RECONCILIATION_REQUIRED);
        assertThat(record.getCorrelationId()).isEqualTo("corr-1");
        assertThat(record.getRelatedAuditLogId()).isEqualTo("audit-1");
        assertThat(record.getActorId()).isEqualTo("super-1");
        assertThat(record.getActorRole()).isEqualTo(Role.SUPER_ADMIN);
        assertThat(record.getTargetUserId()).isEqualTo("admin-7");
        assertThat(record.getTargetRole()).isEqualTo(Role.ADMIN);
        assertThat(record.getFromStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(record.getToStatus()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(record.getOutcome()).isEqualTo(AuditOutcome.FAILED);
        assertThat(record.getFailureCode()).isEqualTo("AUDIT_COMPLETION_FAILED");
        assertThat(record.getCreatedAt()).isEqualTo(NOW);
        assertThat(record.getCompletedAt()).isEqualTo(NOW);
        assertThat(record.getReason()).as("free-text reason is not copied").isNull();
        assertThat(record.getId()).isNull();
    }

    @Test
    @DisplayName("search: reconciliation records can be filtered by action")
    void searchByReconciliationAction() {
        service.search(null, null, "audit_reconciliation_required", null, null, 0, 20);

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(query.capture(), eq(AdminAuditLog.class));
        assertThat(query.getValue().getQueryObject().get("action")).isEqualTo(AdminAuditAction.AUDIT_RECONCILIATION_REQUIRED);
    }

    @Test
    @DisplayName("search: records with identical createdAt are ordered by id in the same direction (stable paging)")
    void searchHasStableSecondarySort() {
        service.search(null, null, null, null, null, 1, 5);

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(query.capture(), eq(AdminAuditLog.class));
        Document sort = query.getValue().getSortObject();
        assertThat(List.copyOf(sort.keySet())).containsExactly("createdAt", "_id");
        assertThat(sort.get("createdAt")).isEqualTo(-1);
        assertThat(sort.get("_id")).isEqualTo(-1);
        assertThat(query.getValue().getSkip()).isEqualTo(5);
        assertThat(query.getValue().getLimit()).isEqualTo(5);
    }

    // =========================================================================
    // F1, F2, F3 Regression Coverage (Role Scoping, Pagination, CSV Export)
    // =========================================================================

    @Test
    @DisplayName("F1: ADMIN is strictly scoped to CUSTOMER and PROVIDER status changes; privileged records are excluded")
    void adminIsScopedToCustomerAndProviderStatusChanges() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());

        service.search(Role.ADMIN, null, null, null, null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        Document filter = queryCaptor.getValue().getQueryObject();
        Document targetRoleDoc = (Document) filter.get("targetRole");
        assertThat(targetRoleDoc).isNotNull();
        Collection inRoles = (Collection) targetRoleDoc.get("$in");
        assertThat(inRoles).containsExactlyInAnyOrder(Role.CUSTOMER, Role.PROVIDER);

        Document actionDoc = (Document) filter.get("action");
        assertThat(actionDoc).isNotNull();
        Collection inActions = (Collection) actionDoc.get("$in");
        assertThat(inActions).containsExactly(AdminAuditAction.ADMIN_STATUS_CHANGED);
    }

    @Test
    @DisplayName("F1: ADMIN cannot bypass scoping even with explicit action or target filters for privileged records")
    void adminCannotBypassScopingWithExplicitFilters() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());

        // Attempt to filter by privileged actions: ADMIN_ROLE_CHANGED or AUDIT_RECONCILIATION_REQUIRED
        service.search(Role.ADMIN, null, null, "admin_role_changed", null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        Document filter = queryCaptor.getValue().getQueryObject();
        // Since action is outside permitted scope, restricted scope condition is enforced on ID
        assertThat(filter.get(AdminAuditLog.FIELD_ID)).isEqualTo("__RESTRICTED_SCOPE__");
    }

    @Test
    @DisplayName("F1: SUPER_ADMIN retains full audit-log visibility across all actions and roles")
    void superAdminRetainsFullAuditLogVisibility() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());

        service.search(Role.SUPER_ADMIN, null, null, null, null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        Document filter = queryCaptor.getValue().getQueryObject();
        assertThat(filter.get("targetRole")).isNull();
        assertThat(filter.get("action")).isNull();
    }

    @Test
    @DisplayName("F1: Effective caller role is derived from authenticated SecurityContext over supplied argument")
    void effectiveCallerRoleDerivedFromSecurityContext() {
        authenticateAs(Role.ADMIN);

        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());

        // Pass SUPER_ADMIN as argument, but user is authenticated as ADMIN
        service.search(Role.SUPER_ADMIN, null, null, null, null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        // ADMIN scoping must be enforced because security context has Role.ADMIN
        Document filter = queryCaptor.getValue().getQueryObject();
        Document targetRoleDoc = (Document) filter.get("targetRole");
        assertThat(targetRoleDoc).isNotNull();
        Collection inRoles = (Collection) targetRoleDoc.get("$in");
        assertThat(inRoles).containsExactlyInAnyOrder(Role.CUSTOMER, Role.PROVIDER);
    }

    @Test
    @DisplayName("F1: Mixed-role records are correctly partitioned between ADMIN and SUPER_ADMIN")
    void mixedRoleAuditRecordsVerification() {
        AdminAuditLog customerLog = AdminAuditLog.pending("c1", "a1", Role.ADMIN, AdminAuditAction.ADMIN_STATUS_CHANGED,
                "cust-1", Role.CUSTOMER, UserStatus.ACTIVE, UserStatus.SUSPENDED, "Customer policy", NOW);
        AdminAuditLog providerLog = AdminAuditLog.pending("c2", "a1", Role.ADMIN, AdminAuditAction.ADMIN_STATUS_CHANGED,
                "prov-1", Role.PROVIDER, UserStatus.ACTIVE, UserStatus.SUSPENDED, "Provider policy", NOW);
        AdminAuditLog adminAccountLog = AdminAuditLog.pending("c3", "sa1", Role.SUPER_ADMIN, AdminAuditAction.ADMIN_ACCOUNT_CREATED,
                "adm-1", Role.ADMIN, null, UserStatus.ACTIVE, "Create admin", NOW);
        AdminAuditLog superAdminRoleLog = AdminAuditLog.pendingRoleChange("c4", "sa1", Role.SUPER_ADMIN,
                "adm-1", Role.ADMIN, Role.SUPER_ADMIN, "Promotion", NOW);

        // For ADMIN search, verify the generated query would strictly filter to CUSTOMER and PROVIDER
        service.search(Role.ADMIN, null, null, null, null, null, null, 0, 20);
        ArgumentCaptor<Query> adminQuery = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(adminQuery.capture(), eq(AdminAuditLog.class));
        Document adminFilter = adminQuery.getValue().getQueryObject();
        Document targetRoles = (Document) adminFilter.get("targetRole");
        Collection inRolesList = (Collection) targetRoles.get("$in");
        assertThat(inRolesList).contains(Role.CUSTOMER, Role.PROVIDER);
        assertThat(inRolesList).doesNotContain(Role.ADMIN, Role.SUPER_ADMIN);

        // For SUPER_ADMIN search, verify unrestricted visibility
        service.search(Role.SUPER_ADMIN, null, null, null, null, null, null, 0, 20);
        ArgumentCaptor<Query> superAdminQuery = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, org.mockito.Mockito.times(2)).find(superAdminQuery.capture(), eq(AdminAuditLog.class));
        Document superFilter = superAdminQuery.getAllValues().get(1).getQueryObject();
        assertThat(superFilter.get("targetRole")).isNull();
    }

    @Test
    @DisplayName("F2: Pagination count uses unpaginated query instance without offset or limit")
    void paginationCountUsesUnpaginatedQuery() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(java.util.Collections.nCopies(20, pending()));
        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(73L);

        AdminPageResponse<AdminAuditLogResponse> response =
                service.search(Role.SUPER_ADMIN, "super-1", null, null, null, null, null, 1, 20);

        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Query> countCaptor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(findCaptor.capture(), eq(AdminAuditLog.class));
        verify(mongoTemplate).count(countCaptor.capture(), eq(AdminAuditLog.class));

        Query findQuery = findCaptor.getValue();
        Query countQuery = countCaptor.getValue();

        // Content query must have pageable skip and limit
        assertThat(findQuery.getSkip()).isEqualTo(20);
        assertThat(findQuery.getLimit()).isEqualTo(20);

        // Count query must NOT have skip or limit (unpaginated)
        assertThat(countQuery.getSkip()).isEqualTo(0);
        assertThat(countQuery.getLimit()).isEqualTo(0);

        // Filter criteria must be identical between content and count queries
        assertThat(findQuery.getQueryObject().get("actorId")).isEqualTo("super-1");
        assertThat(countQuery.getQueryObject().get("actorId")).isEqualTo("super-1");

        // Verify correct pagination totals with collection > page size
        assertThat(response.totalElements()).isEqualTo(73L);
        assertThat(response.totalPages()).isEqualTo(4); // ceil(73 / 20) = 4
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(20);
    }

    @Test
    @DisplayName("F1 & F2: CSV export enforces the same record-level authorization scoping as JSON endpoint")
    void csvExportEnforcesSameScopingAsJson() {
        AdminAuditLog logEntry = mock(AdminAuditLog.class);
        when(logEntry.getCreatedAt()).thenReturn(NOW);
        when(logEntry.getActorId()).thenReturn("admin-1");
        when(logEntry.getActorRole()).thenReturn(Role.ADMIN);
        when(logEntry.getAction()).thenReturn(AdminAuditAction.ADMIN_STATUS_CHANGED);
        when(logEntry.getTargetUserId()).thenReturn("+target-hack");
        when(logEntry.getReason()).thenReturn("=SUM(A1:A10)");

        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of(logEntry));

        AdminAuditLogService.CsvExport export = service.exportCsv(Role.ADMIN, null, null, null, null, null, null);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        // Enforces customer/provider scoping in CSV export
        Document filter = queryCaptor.getValue().getQueryObject();
        Document targetRoleDoc = (Document) filter.get("targetRole");
        assertThat(targetRoleDoc).isNotNull();
        Collection inRoles = (Collection) targetRoleDoc.get("$in");
        assertThat(inRoles).containsExactlyInAnyOrder(Role.CUSTOMER, Role.PROVIDER);

        // Check CSV formatting, BOM, and formula escaping
        assertThat(export).isNotNull();
        assertThat(export.rows()).isEqualTo(1);
        String csv = new String(export.bytes(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF");
        assertThat(csv).contains("Time,Admin,Role,Action,Target,Details");
        assertThat(csv).contains("'+target-hack");
        assertThat(csv).contains("'=SUM(A1:A10)");
    }

    @Test
    @DisplayName("getSummary computes critical mutations count and ledger health span")
    void getSummaryComputesCriticalMutationsAndLedgerHealth() {
        authenticateAs(Role.SUPER_ADMIN);
        Instant oldestTime = Instant.parse("2026-11-01T08:00:00Z");
        Instant newestTime = Instant.parse("2026-11-12T08:00:00Z");

        AdminAuditLog oldest = mock(AdminAuditLog.class);
        when(oldest.getCreatedAt()).thenReturn(oldestTime);
        AdminAuditLog newest = mock(AdminAuditLog.class);
        when(newest.getCreatedAt()).thenReturn(newestTime);

        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(93L, 88L, 0L);
        when(mongoTemplate.findOne(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(oldest, newest);

        AdminAuditLogSummaryResponse summary = service.getSummary(
                null, null, null, null, "2026-11-01T00:00:00Z", "2026-11-12T23:59:59Z");

        assertThat(summary.criticalMutations().available()).isTrue();
        assertThat(summary.criticalMutations().count()).isEqualTo(88L);
        assertThat(summary.criticalMutations().actions()).containsExactlyInAnyOrder(
                "ADMIN_ACCOUNT_CREATED", "ADMIN_STATUS_CHANGED",
                "ADMIN_ROLE_CHANGED", "PLATFORM_SETTINGS_UPDATED");

        assertThat(summary.ledgerHealth().available()).isTrue();
        assertThat(summary.ledgerHealth().status()).isEqualTo("Append-only (write-only collection)");
        assertThat(summary.ledgerHealth().appendOnly()).isTrue();
        assertThat(summary.ledgerHealth().totalEvents()).isEqualTo(93L);
        assertThat(summary.ledgerHealth().oldestEventAt()).isEqualTo(oldestTime);
        assertThat(summary.ledgerHealth().newestEventAt()).isEqualTo(newestTime);
        assertThat(summary.ledgerHealth().timestampsOrdered()).isTrue();
        assertThat(summary.ledgerHealth().reconciliationEvents()).isZero();
    }

    @Test
    @DisplayName("getSummary returns 0 and Append-only policy with null timestamps when range is empty")
    void getSummaryHandlesEmptyRangeCleanly() {
        authenticateAs(Role.SUPER_ADMIN);
        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(0L, 0L, 0L);

        AdminAuditLogSummaryResponse summary = service.getSummary(
                null, null, null, null, "2026-11-01T00:00:00Z", "2026-11-02T00:00:00Z");

        assertThat(summary.criticalMutations().available()).isTrue();
        assertThat(summary.criticalMutations().count()).isZero();
        assertThat(summary.ledgerHealth().available()).isTrue();
        assertThat(summary.ledgerHealth().status()).isEqualTo("Append-only (write-only collection)");
        assertThat(summary.ledgerHealth().totalEvents()).isZero();
        assertThat(summary.ledgerHealth().oldestEventAt()).isNull();
        assertThat(summary.ledgerHealth().newestEventAt()).isNull();
    }

    @Test
    @DisplayName("getSummary surfaces reconciliation events as an open concern")
    void getSummarySurfacesReconciliationEvents() {
        authenticateAs(Role.SUPER_ADMIN);
        Instant t = Instant.parse("2026-11-10T08:00:00Z");
        AdminAuditLog log = mock(AdminAuditLog.class);
        when(log.getCreatedAt()).thenReturn(t);

        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(15L, 4L, 2L);
        when(mongoTemplate.findOne(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(log, log);

        AdminAuditLogSummaryResponse summary = service.getSummary(
                null, null, null, null, null, null);

        assertThat(summary.ledgerHealth().available()).isTrue();
        assertThat(summary.ledgerHealth().status()).isEqualTo("Reconciliation Required");
        assertThat(summary.ledgerHealth().reconciliationEvents()).isEqualTo(2L);
    }

    @Test
    @DisplayName("recordSettingsIntentIdempotently uses atomic upsert keyed by intentId so retries never duplicate")
    void recordSettingsIntentIdempotentlyPreventsDuplicatesOnRetry() {
        Instant t = Instant.parse("2026-11-10T08:00:00Z");
        AdminAuditLog existing = AdminAuditLog.pending("booking:v2", "admin-1", Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", t);
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                eq(AdminAuditLog.class)))
                .thenReturn(existing);

        AdminAuditLog first = service.recordSettingsIntentIdempotently(
                "booking:v2", "admin-1", Role.SUPER_ADMIN, "setting:booking", "diff", t);
        AdminAuditLog retry = service.recordSettingsIntentIdempotently(
                "booking:v2", "admin-1", Role.SUPER_ADMIN, "setting:booking", "diff", t);

        assertThat(first).isSameAs(existing);
        assertThat(retry).isSameAs(existing);
        // Never calls repository.insert() directly; uses atomic $setOnInsert upsert keyed by correlationId = intentId
        verify(repository, org.mockito.Mockito.never()).insert(any(AdminAuditLog.class));
        verify(mongoTemplate, org.mockito.Mockito.times(2)).findAndModify(
                any(Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                eq(AdminAuditLog.class));
    }

    @Test
    @DisplayName("getSummary surfaces pending settings audit intents as a reconciliation concern")
    void getSummarySurfacesPendingSettingsAuditIntents() {
        authenticateAs(Role.SUPER_ADMIN);
        Instant t = Instant.parse("2026-11-10T08:00:00Z");
        AdminAuditLog log = mock(AdminAuditLog.class);
        when(log.getCreatedAt()).thenReturn(t);

        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(10L, 2L, 0L);
        when(mongoTemplate.findOne(any(Query.class), eq(AdminAuditLog.class)))
                .thenReturn(log, log);
        when(mongoTemplate.find(any(Query.class), eq(org.bson.Document.class),
                eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(List.of(new org.bson.Document("_id", "booking")
                        .append("pendingAuditIntents", List.of(new org.bson.Document("intentId", "booking:v2")))));

        AdminAuditLogSummaryResponse summary = service.getSummary(
                null, null, null, null, null, null);

        assertThat(summary.ledgerHealth().status()).isEqualTo("Reconciliation Required");
        assertThat(summary.ledgerHealth().reconciliationEvents()).isEqualTo(1L);
    }
}
