package com.gamagerecruiters.marketplace.modules.admin.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.Mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.AuditOutcome;
import com.gamagerecruiters.marketplace.modules.admin.domain.PlatformSetting;
import com.gamagerecruiters.marketplace.modules.admin.dto.PlatformSettingsGroupResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.UpdatePlatformSettingsRequest;
import com.gamagerecruiters.marketplace.modules.admin.repository.PlatformSettingRepository;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

@ExtendWith(MockitoExtension.class)
class PlatformSettingsServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String ADMIN_ID = "super-admin-1";

    @Mock
    private PlatformSettingRepository repository;

    @Mock
    private AdminAuditLogService auditLogService;

    @Mock
    private MongoTemplate mongoTemplate;

    private PlatformSettingsService service;

    @BeforeEach
    void setUp() {
        service = new PlatformSettingsService(repository, auditLogService, mongoTemplate, CLOCK);
    }

    @Test
    @DisplayName("seedDefaults: seeds missing keys with SRS defaults")
    void seedsMissingDefaults() {
        when(repository.findByKey(anyString())).thenReturn(Optional.empty());

        service.seedDefaults();

        ArgumentCaptor<PlatformSetting> captor = ArgumentCaptor.forClass(PlatformSetting.class);
        verify(repository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        List<PlatformSetting> saved = captor.getAllValues();

        assertThat(saved).anyMatch(s -> "min_booking_notice_hours".equals(s.getKey()) && Integer.valueOf(3).equals(s.getValue()));
        assertThat(saved).noneMatch(s -> "ai_flag_threshold".equals(s.getKey()));
        assertThat(saved).anyMatch(s -> "provider_cancellation_refund_pct".equals(s.getKey()) && Integer.valueOf(100).equals(s.getValue()));
    }

    @Test
    @DisplayName("updateGroup: optimistic version conflict throws 409")
    void versionConflictThrows409() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 2L)
        );
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 5));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");
    }

    @Test
    @DisplayName("validateBooking: negative or non-positive value is rejected with 400")
    void bookingValidationRejectsNonPositive() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", -1));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");
    }

    @Test
    @DisplayName("validateCancellation: provider_cancellation_refund_pct cannot be changed from 100")
    void providerCancellationPctIsLocked() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("provider_cancellation_refund_pct", 100, "PERCENTAGE", "cancellation", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("cancellation")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("provider_cancellation_refund_pct", 80));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "cancellation", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("LOCKED_SETTING_READONLY");
    }

    @Test
    @DisplayName("rejectsUnknownSettingKey: update with keys not belonging to group throws 400 UNKNOWN_SETTING_KEY")
    void rejectsUnknownSettingKey() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of(
                "min_booking_notice_hours", 4,
                "unsupported_key", 10
        ));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("UNKNOWN_SETTING_KEY");
    }

    @Test
    @DisplayName("rejectsFractionalInteger: fractional input for integer/percentage setting throws 400")
    void rejectsFractionalInteger() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 3.5));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");
    }

    @Test
    @DisplayName("rejectsOutOfRangeInteger: numeric input exceeding 32-bit integer range throws 400")
    void rejectsOutOfRangeInteger() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 3000000000L));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");
    }

    @Test
    @DisplayName("rejectsNonFiniteDecimal: NaN or Infinity inputs throw 400")
    void rejectsNonFiniteDecimal() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("provider_penalty_pct", 30, "PERCENTAGE", "penalty", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("penalty")).thenReturn(settings);

        UpdatePlatformSettingsRequest nanRequest = new UpdatePlatformSettingsRequest(1L, Map.of("provider_penalty_pct", "NaN"));
        ApiException nanEx = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "penalty", nanRequest),
                ApiException.class
        );
        assertThat(nanEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(nanEx.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");

        UpdatePlatformSettingsRequest infRequest = new UpdatePlatformSettingsRequest(1L, Map.of("provider_penalty_pct", Double.POSITIVE_INFINITY));
        ApiException infEx = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "penalty", infRequest),
                ApiException.class
        );
        assertThat(infEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(infEx.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");
    }

    @Test
    @DisplayName("locked provider cancellation percentage rejects fractional value 100.9")
    void lockedProviderCancellationPctRejectsFractional() {
        List<PlatformSetting> settings = List.of(
                new PlatformSetting("provider_cancellation_refund_pct", 100, "PERCENTAGE", "cancellation", "sys", NOW, 1L)
        );
        when(repository.findByGroupOrderByKeyAsc("cancellation")).thenReturn(settings);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("provider_cancellation_refund_pct", 100.9));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "cancellation", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo("INVALID_SETTING_VALUE");
    }

    @Test
    @DisplayName("ai_thresholds group is removed and rejected as SETTINGS_GROUP_NOT_FOUND")
    void aiThresholdsGroupRejected() {
        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("ai_flag_threshold", 0.5));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "ai_thresholds", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_GROUP_NOT_FOUND");
    }

    @Test
    @DisplayName("updateGroup: records critical audit entry and increments version")
    void updateGroupRecordsAuditAndSaves() {
        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        PlatformSetting buffer = new PlatformSetting("default_buffer_minutes", 30, "INTEGER", "booking", "sys", NOW, 1L);
        List<PlatformSetting> settings = List.of(notice, buffer);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-1", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-123");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        PlatformSettingsGroupResponse response = service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request);

        ArgumentCaptor<AdminAuditLog> auditCaptor = ArgumentCaptor.forClass(AdminAuditLog.class);
        verify(auditLogService).recordPending(auditCaptor.capture());
        AdminAuditLog capturedAudit = auditCaptor.getValue();
        assertThat(capturedAudit.getAction()).isEqualTo(AdminAuditAction.PLATFORM_SETTINGS_UPDATED);
        assertThat(capturedAudit.getTargetUserId()).isEqualTo("setting:booking");
        assertThat(capturedAudit.getReason()).contains("min_booking_notice_hours: 3 -> 4");

        verify(auditLogService).markSuccess("audit-123");
        verify(repository).saveAll(any());
        assertThat(response.version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("updateGroup: competing update using same version fails atomic group check and receives SETTINGS_VERSION_CONFLICT")
    void competingUpdateWithSameVersionThrowsConflict() {
        PlatformSetting responsePeriod = new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", "dispute", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("dispute")).thenReturn(List.of(responsePeriod));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-compete", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:dispute", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-compete");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        // Simulate competing update: updateFirst returns 0 matched count because version was already incremented by concurrent request
        com.mongodb.client.result.UpdateResult zeroMatched = com.mongodb.client.result.UpdateResult.acknowledged(0L, 0L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(zeroMatched);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("dispute_response_period_hours", 48));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "dispute", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");

        // Verify audit log marked as failed with conflict code
        verify(auditLogService).markFailed("audit-compete", "SETTINGS_VERSION_CONFLICT");
        // Verify repository.saveAll was NEVER called — no settings modified
        verify(repository, org.mockito.Mockito.never()).saveAll(any());
    }

    @Test
    @DisplayName("updateGroup: failed multi-setting persistence marks audit FAILED and does not leave partially applied config")
    void failedMultiSettingPersistenceRollsBack() {
        PlatformSetting responsePeriod = new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", "dispute", "sys", NOW, 1L);
        PlatformSetting appealWindow = new PlatformSetting("dispute_appeal_window_hours", 48, "INTEGER", "dispute", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("dispute")).thenReturn(List.of(responsePeriod, appealWindow));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-fail", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:dispute", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-fail");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        // Simulate database failure during saveAll
        org.springframework.dao.DataIntegrityViolationException dbError =
                new org.springframework.dao.DataIntegrityViolationException("Database disk error during multi-save");
        when(repository.saveAll(any())).thenThrow(dbError);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of(
                "dispute_response_period_hours", 48,
                "dispute_appeal_window_hours", 24
        ));

        Throwable thrown = catchThrowable(() -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "dispute", request));

        assertThat(thrown).isInstanceOf(RuntimeException.class);
        verify(auditLogService).markFailed("audit-fail", "DataIntegrityViolationException");
        verify(auditLogService, org.mockito.Mockito.never()).markSuccess(any());

        // Verify values were reverted and not left in partially modified state
        assertThat(responsePeriod.getValue()).isEqualTo(72);
        assertThat(appealWindow.getValue()).isEqualTo(48);
        assertThat(responsePeriod.getVersion()).isEqualTo(1L);
        assertThat(appealWindow.getVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("updateGroup: executes in single transaction when TransactionOperations is provided")
    void executesInSingleTransactionWhenAvailable() {
        org.springframework.transaction.support.TransactionOperations txOperations =
                new org.springframework.transaction.support.TransactionOperations() {
                    @Override
                    public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                        return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
                    }
                };

        PlatformSettingsService txService = new PlatformSettingsService(
                repository, auditLogService, mongoTemplate, txOperations, CLOCK
        );

        PlatformSetting responsePeriod = new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", "dispute", "sys", NOW, 1L);
        PlatformSetting appealWindow = new PlatformSetting("dispute_appeal_window_hours", 48, "INTEGER", "dispute", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("dispute")).thenReturn(List.of(responsePeriod, appealWindow));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-tx", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:dispute", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-tx");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of(
                "dispute_response_period_hours", 48,
                "dispute_appeal_window_hours", 24
        ));

        PlatformSettingsGroupResponse response = txService.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "dispute", request);

        assertThat(response.version()).isEqualTo(2L);
        verify(repository).saveAll(any());
        verify(auditLogService).markSuccess("audit-tx");
    }

    @Test
    @DisplayName("updateGroup: overlapping update with conflicting version does not overwrite version metadata")
    void overlappingUpdatePreventsVersionOverwrite() {
        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-overlap", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-overlap");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        // Competing admin already advanced version from 1 to 2
        com.mongodb.client.result.UpdateResult conflict = com.mongodb.client.result.UpdateResult.acknowledged(0L, 0L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(conflict);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");
        verify(repository, org.mockito.Mockito.never()).saveAll(any());
        verify(auditLogService).markFailed("audit-overlap", "SETTINGS_VERSION_CONFLICT");
    }

    @Test
    @DisplayName("updateGroup: failed transactional update aborts cleanly and does not perform manual database compensation")
    void failedTransactionalUpdateDoesNotPerformManualCompensation() {
        org.springframework.transaction.support.TransactionOperations txOperations =
                new org.springframework.transaction.support.TransactionOperations() {
                    @Override
                    public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                        return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
                    }
                };

        PlatformSettingsService txService = new PlatformSettingsService(
                repository, auditLogService, mongoTemplate, txOperations, CLOCK
        );

        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-tx-fail", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-tx-fail");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        // Simulate failure during repository.saveAll inside transaction
        when(repository.saveAll(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("DB error inside tx"));

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 5));

        Throwable thrown = catchThrowable(() -> txService.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request));

        assertThat(thrown).isInstanceOf(RuntimeException.class);
        verify(auditLogService).markFailed("audit-tx-fail", "DataIntegrityViolationException");

        // Crucial: In transactional mode, updateFirst should ONLY be called once (the initial version check),
        // and NEVER called again for rollback compensation!
        verify(mongoTemplate, org.mockito.Mockito.times(1)).updateFirst(any(), any(), anyString());
    }

    @Test
    @DisplayName("updateGroup: write conflict in transaction maps to 409 SETTINGS_VERSION_CONFLICT")
    void writeConflictInTransactionMapsTo409() {
        org.springframework.transaction.support.TransactionOperations txOperations =
                new org.springframework.transaction.support.TransactionOperations() {
                    @Override
                    public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                        return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
                    }
                };

        PlatformSettingsService txService = new PlatformSettingsService(
                repository, auditLogService, mongoTemplate, txOperations, CLOCK
        );

        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-conflict", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-conflict");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        // Simulate Mongo write conflict (code 112)
        com.mongodb.MongoException writeConflict = new com.mongodb.MongoCommandException(
                org.bson.BsonDocument.parse("{ok: 0, errmsg: 'WriteConflict', code: 112}"),
                new com.mongodb.ServerAddress()
        );
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenThrow(writeConflict);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        ApiException ex = catchThrowableOfType(
                () -> txService.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");
        verify(auditLogService).markFailed("audit-conflict", "SETTINGS_VERSION_CONFLICT");
    }

    @Test
    @DisplayName("updateGroup: audit completion failure does not fail successfully committed settings")
    void auditCompletionFailureDoesNotFailCommittedSettings() {
        org.springframework.transaction.support.TransactionOperations txOperations =
                new org.springframework.transaction.support.TransactionOperations() {
                    @Override
                    public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                        return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
                    }
                };

        PlatformSettingsService txService = new PlatformSettingsService(
                repository, auditLogService, mongoTemplate, txOperations, CLOCK
        );

        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        AdminAuditLog pendingLog = AdminAuditLog.pending("corr-audit-fail", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingLog, "id", "audit-fail-id");
        when(auditLogService.recordPending(any())).thenReturn(pendingLog);

        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        // Simulate auditLogService.markSuccess throwing an error
        org.mockito.Mockito.doThrow(new RuntimeException("Audit DB transient timeout"))
                .when(auditLogService).markSuccess("audit-fail-id");

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        // Should NOT throw an exception, because persistence succeeded!
        PlatformSettingsGroupResponse response = txService.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request);

        assertThat(response).isNotNull();
        assertThat(response.version()).isEqualTo(2L);
        verify(repository).saveAll(any());
    }

    @Test
    @DisplayName("internal typed accessors return typed values or defaults")
    void internalAccessors() {
        when(repository.findByKey("default_buffer_minutes"))
                .thenReturn(Optional.of(new PlatformSetting("default_buffer_minutes", 45, "INTEGER", "booking", "sys", NOW, 1L)));
        when(repository.findByKey("missing_key")).thenReturn(Optional.empty());

        assertThat(service.getInt("default_buffer_minutes", 30)).isEqualTo(45);
        assertThat(service.getInt("missing_key", 30)).isEqualTo(30);
    }

    @Test
    @DisplayName("updateGroup: falls back to non-transactional save on standalone MongoDB and persists penalty")
    void updateGroupFallsBackWhenTransactionsUnsupportedAndPersistsPenalty() {
        org.springframework.transaction.support.TransactionOperations txOps =
                org.mockito.Mockito.mock(org.springframework.transaction.support.TransactionOperations.class);
        org.mockito.Mockito.doThrow(new org.springframework.transaction.CannotCreateTransactionException(
                        "Sessions are not supported by the MongoDB cluster to which this client is connected"))
                .when(txOps).executeWithoutResult(any());

        PlatformSettingsService txService = new PlatformSettingsService(
                repository, auditLogService, mongoTemplate, txOps, Clock.fixed(NOW, java.time.ZoneOffset.UTC));

        PlatformSetting penalty = new PlatformSetting("provider_penalty_pct", 30, "PERCENTAGE", "penalty", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("penalty")).thenReturn(List.of(penalty));

        AdminAuditLog pendingAudit = AdminAuditLog.pending("corr-fallback", ADMIN_ID, Role.SUPER_ADMIN,
                AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:penalty", null, null, null, "diff", NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(pendingAudit, "id", "audit-tx-fallback");
        when(auditLogService.recordPending(any())).thenReturn(pendingAudit);

        org.bson.Document groupDoc = new org.bson.Document("_id", "penalty").append("version", 1L);
        when(mongoTemplate.findById("penalty", org.bson.Document.class, PlatformSettingsService.SETTINGS_GROUPS_COLLECTION))
                .thenReturn(groupDoc);
        com.mongodb.client.result.UpdateResult matched = com.mongodb.client.result.UpdateResult.acknowledged(1L, 1L, null);
        when(mongoTemplate.updateFirst(any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(matched);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("provider_penalty_pct", 20));
        PlatformSettingsGroupResponse response = txService.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "penalty", request);

        assertThat(response.values()).containsEntry("provider_penalty_pct", 20);
        assertThat(response.version()).isEqualTo(2L);
        verify(repository).saveAll(any());
        verify(auditLogService).markSuccess("audit-tx-fallback");
    }
}
