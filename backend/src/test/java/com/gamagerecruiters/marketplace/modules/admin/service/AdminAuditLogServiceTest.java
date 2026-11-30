package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.AuditOutcome;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAuditLogResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminPageResponse;
import com.gamagerecruiters.marketplace.modules.admin.repository.AdminAuditLogRepository;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

class AdminAuditLogServiceTest {

    private MongoTemplate mongoTemplate;
    private AdminAuditLogRepository repository;
    private Clock clock;
    private AdminAuditLogService service;

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    @BeforeEach
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);
        repository = mock(AdminAuditLogRepository.class);
        clock = Clock.fixed(NOW, COLOMBO_ZONE);
        service = new AdminAuditLogService(repository, mongoTemplate, clock);
    }

    @Test
    @DisplayName("ADMIN role receives scoped query limited to customer/provider records or status changes")
    void adminReceivesScopedQuery() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class))).thenReturn(0L);

        service.search(Role.ADMIN, null, null, null, null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        String queryString = queryCaptor.getValue().getQueryObject().toString();
        assertThat(queryString).contains("targetRole");
        assertThat(queryString).contains("CUSTOMER");
        assertThat(queryString).contains("PROVIDER");
    }

    @Test
    @DisplayName("SUPER_ADMIN role receives unscoped query without targetRole restrictions")
    void superAdminReceivesUnscopedQuery() {
        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(AdminAuditLog.class))).thenReturn(0L);

        service.search(Role.SUPER_ADMIN, null, null, null, null, null, null, 0, 20);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(AdminAuditLog.class));

        String queryString = queryCaptor.getValue().getQueryObject().toString();
        assertThat(queryString).doesNotContain("targetRole");
    }

    @Test
    @DisplayName("CSV export outputs Colombo formatted timestamps and escapes formula injection characters")
    void csvExportEscapingAndFormatting() {
        AdminAuditLog logEntry = mock(AdminAuditLog.class);
        when(logEntry.getCreatedAt()).thenReturn(NOW);
        when(logEntry.getActorId()).thenReturn("admin-1");
        when(logEntry.getActorRole()).thenReturn(Role.ADMIN);
        when(logEntry.getAction()).thenReturn(AdminAuditAction.ADMIN_STATUS_CHANGED);
        when(logEntry.getTargetUserId()).thenReturn("+target-hack");
        when(logEntry.getReason()).thenReturn("=SUM(A1:A10)");

        when(mongoTemplate.find(any(Query.class), eq(AdminAuditLog.class))).thenReturn(List.of(logEntry));

        AdminAuditLogService.CsvExport export = service.exportCsv(Role.ADMIN, null, null, null, null, null, null);

        assertThat(export).isNotNull();
        assertThat(export.rows()).isEqualTo(1);
        String csv = new String(export.bytes(), StandardCharsets.UTF_8);

        // Starts with UTF-8 BOM
        assertThat(csv).startsWith("\uFEFF");
        // Time is formatted in Asia/Colombo (+05:30 -> 15:30:00)
        assertThat(csv).contains("2026-11-30 15:30:00");
        // Formula injection in target is escaped
        assertThat(csv).contains("'+target-hack");
        // Formula injection in reason is escaped
        assertThat(csv).contains("'=SUM(A1:A10)");
    }
}
