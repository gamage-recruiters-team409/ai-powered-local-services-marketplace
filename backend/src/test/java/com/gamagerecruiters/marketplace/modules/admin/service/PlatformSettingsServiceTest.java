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
    @DisplayName("updateGroup: embeds durable audit intent in atomic findAndModify, delivers idempotently, and pulls intent")
    void updateGroupRecordsAuditAndSaves() {
        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        PlatformSetting buffer = new PlatformSetting("default_buffer_minutes", 30, "INTEGER", "booking", "sys", NOW, 1L);
        List<PlatformSetting> settings = List.of(notice, buffer);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(settings);

        org.bson.Document updatedDoc = new org.bson.Document("_id", "booking")
                .append("version", 2L)
                .append("values", Map.of("min_booking_notice_hours", 4, "default_buffer_minutes", 30));
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(updatedDoc);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        PlatformSettingsGroupResponse response = service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request);

        ArgumentCaptor<String> reasonCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordSettingsIntentIdempotently(
                org.mockito.ArgumentMatchers.eq("booking:v2"),
                org.mockito.ArgumentMatchers.eq(ADMIN_ID),
                org.mockito.ArgumentMatchers.eq(Role.SUPER_ADMIN),
                org.mockito.ArgumentMatchers.eq("setting:booking"),
                reasonCaptor.capture(),
                org.mockito.ArgumentMatchers.eq(NOW)
        );
        assertThat(reasonCaptor.getValue()).contains("min_booking_notice_hours: 3 -> 4");

        // Intent is pulled from pendingAuditIntents after successful delivery
        verify(mongoTemplate).updateFirst(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)
        );
        assertThat(response.version()).isEqualTo(2L);
        assertThat(response.values()).containsEntry("min_booking_notice_hours", 4);
    }

    @Test
    @DisplayName("updateGroup: two concurrent admins with same version — second gets 409 and writes no audit entry")
    void competingUpdateWithSameVersionThrowsConflict() {
        PlatformSetting responsePeriod = new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", "dispute", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("dispute")).thenReturn(List.of(responsePeriod));

        org.bson.Document firstCommitted = new org.bson.Document("_id", "dispute")
                .append("version", 2L)
                .append("values", Map.of("dispute_response_period_hours", 24));

        // Admin 1 succeeds (findAndModify returns updated doc); Admin 2 with stale version 1 gets null
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(firstCommitted)
                .thenReturn(null);

        PlatformSettingsGroupResponse firstResponse = service.updateGroup(
                "admin-1", Role.SUPER_ADMIN, "dispute",
                new UpdatePlatformSettingsRequest(1L, Map.of("dispute_response_period_hours", 24)));
        assertThat(firstResponse.version()).isEqualTo(2L);

        // Reset in-memory entity value/version as if Admin 2 had read stale version 1 before Admin 1 committed
        responsePeriod.setValue(72);
        responsePeriod.setVersion(1L);

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup("admin-2", Role.SUPER_ADMIN, "dispute",
                        new UpdatePlatformSettingsRequest(1L, Map.of("dispute_response_period_hours", 48))),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");

        // Audit intent was delivered ONLY once (for Admin 1), never for the rejected Admin 2
        verify(auditLogService, org.mockito.Mockito.times(1))
                .recordSettingsIntentIdempotently(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("updateGroup: persistence failure leaves version unchanged and writes no audit entry")
    void failedPersistenceLeavesVersionUnchangedAndWritesNoAudit() {
        PlatformSetting responsePeriod = new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", "dispute", "sys", NOW, 1L);
        PlatformSetting appealWindow = new PlatformSetting("dispute_appeal_window_hours", 48, "INTEGER", "dispute", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("dispute")).thenReturn(List.of(responsePeriod, appealWindow));

        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("MongoDB write timeout"));

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of(
                "dispute_response_period_hours", 48,
                "dispute_appeal_window_hours", 24
        ));

        Throwable thrown = catchThrowable(() -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "dispute", request));

        assertThat(thrown).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
        verify(auditLogService, org.mockito.Mockito.never())
                .recordSettingsIntentIdempotently(any(), any(), any(), any(), any(), any());
        verify(repository, org.mockito.Mockito.never()).saveAll(any());
    }

    @Test
    @DisplayName("updateGroup: write conflict exception maps to 409 SETTINGS_VERSION_CONFLICT with no audit")
    void writeConflictMapsTo409WithNoAudit() {
        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        com.mongodb.MongoException writeConflict = new com.mongodb.MongoCommandException(
                org.bson.BsonDocument.parse("{ok: 0, errmsg: 'WriteConflict', code: 112}"),
                new com.mongodb.ServerAddress()
        );
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenThrow(writeConflict);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        ApiException ex = catchThrowableOfType(
                () -> service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request),
                ApiException.class
        );

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getErrorCode()).isEqualTo("SETTINGS_VERSION_CONFLICT");
        verify(auditLogService, org.mockito.Mockito.never())
                .recordSettingsIntentIdempotently(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("updateGroup + reconcile: audit failure keeps committed settings and durable intent, then reconciler recovers idempotently")
    void auditFailureKeepsSettingsAndIntentThenReconcilerRecovers() {
        PlatformSetting notice = new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", "booking", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("booking")).thenReturn(List.of(notice));

        org.bson.Document durableIntent = new org.bson.Document()
                .append("intentId", "booking:v2")
                .append("group", "booking")
                .append("version", 2L)
                .append("actorId", ADMIN_ID)
                .append("actorRole", "SUPER_ADMIN")
                .append("targetUserId", "setting:booking")
                .append("reason", "[booking] min_booking_notice_hours: 3 -> 4")
                .append("createdAt", NOW);

        org.bson.Document updatedDoc = new org.bson.Document("_id", "booking")
                .append("version", 2L)
                .append("values", Map.of("min_booking_notice_hours", 4))
                .append("pendingAuditIntents", List.of(durableIntent));
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(updatedDoc);

        // First delivery fails (e.g., audit DB timeout), second succeeds when reconciler runs
        org.mockito.Mockito.doThrow(new RuntimeException("Audit DB transient timeout"))
                .doReturn(AdminAuditLog.pending("booking:v2", ADMIN_ID, Role.SUPER_ADMIN,
                        AdminAuditAction.PLATFORM_SETTINGS_UPDATED, "setting:booking", null, null, null,
                        "[booking] min_booking_notice_hours: 3 -> 4", NOW))
                .when(auditLogService)
                .recordSettingsIntentIdempotently(any(), any(), any(), any(), any(), any());

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("min_booking_notice_hours", 4));

        // Settings commit must NOT be reverted on audit delivery failure
        PlatformSettingsGroupResponse response = service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "booking", request);
        assertThat(response).isNotNull();
        assertThat(response.version()).isEqualTo(2L);
        assertThat(response.values()).containsEntry("min_booking_notice_hours", 4);
        // Intent was NOT pulled on failure
        verify(mongoTemplate, org.mockito.Mockito.never()).updateFirst(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)
        );

        // Deferred reconciler picks up the durable intent, delivers idempotently, and pulls it
        when(mongoTemplate.find(
                any(org.springframework.data.mongodb.core.query.Query.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(List.of(updatedDoc));

        int reconciled = service.reconcilePendingAuditIntents();
        assertThat(reconciled).isEqualTo(1);
        verify(auditLogService, org.mockito.Mockito.times(2)).recordSettingsIntentIdempotently(
                org.mockito.ArgumentMatchers.eq("booking:v2"),
                org.mockito.ArgumentMatchers.eq(ADMIN_ID),
                org.mockito.ArgumentMatchers.eq(Role.SUPER_ADMIN),
                org.mockito.ArgumentMatchers.eq("setting:booking"),
                org.mockito.ArgumentMatchers.contains("min_booking_notice_hours: 3 -> 4"),
                org.mockito.ArgumentMatchers.eq(NOW)
        );
        verify(mongoTemplate, org.mockito.Mockito.times(1)).updateFirst(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)
        );
    }

    @Test
    @DisplayName("internal typed accessors read from authoritative settings_groups document and fall back to defaults")
    void internalAccessors() {
        when(repository.findByKey("default_buffer_minutes"))
                .thenReturn(Optional.of(new PlatformSetting("default_buffer_minutes", 30, "INTEGER", "booking", "sys", NOW, 1L)));
        when(mongoTemplate.findById("booking", org.bson.Document.class, PlatformSettingsService.SETTINGS_GROUPS_COLLECTION))
                .thenReturn(new org.bson.Document("_id", "booking").append("version", 2L).append("values", Map.of("default_buffer_minutes", 45)));
        when(repository.findByKey("missing_key")).thenReturn(Optional.empty());

        assertThat(service.getInt("default_buffer_minutes", 30)).isEqualTo(45);
        assertThat(service.getInt("missing_key", 30)).isEqualTo(30);
    }

    @Test
    @DisplayName("updateGroup: standalone MongoDB persists penalty atomically via single-doc findAndModify")
    void updateGroupPersistsPenaltyAtomicallyOnStandaloneMongo() {
        PlatformSetting penalty = new PlatformSetting("provider_penalty_pct", 30, "PERCENTAGE", "penalty", "sys", NOW, 1L);
        when(repository.findByGroupOrderByKeyAsc("penalty")).thenReturn(List.of(penalty));

        org.bson.Document groupDoc = new org.bson.Document("_id", "penalty")
                .append("version", 1L)
                .append("values", Map.of("provider_penalty_pct", 30));
        when(mongoTemplate.findById("penalty", org.bson.Document.class, PlatformSettingsService.SETTINGS_GROUPS_COLLECTION))
                .thenReturn(groupDoc);

        org.bson.Document updatedDoc = new org.bson.Document("_id", "penalty")
                .append("version", 2L)
                .append("values", Map.of("provider_penalty_pct", 20));
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(org.bson.Document.class),
                org.mockito.ArgumentMatchers.eq(PlatformSettingsService.SETTINGS_GROUPS_COLLECTION)))
                .thenReturn(updatedDoc);

        UpdatePlatformSettingsRequest request = new UpdatePlatformSettingsRequest(1L, Map.of("provider_penalty_pct", 20));
        PlatformSettingsGroupResponse response = service.updateGroup(ADMIN_ID, Role.SUPER_ADMIN, "penalty", request);

        assertThat(response.values()).containsEntry("provider_penalty_pct", 20);
        assertThat(response.version()).isEqualTo(2L);
        verify(auditLogService).recordSettingsIntentIdempotently(
                org.mockito.ArgumentMatchers.eq("penalty:v2"),
                org.mockito.ArgumentMatchers.eq(ADMIN_ID),
                org.mockito.ArgumentMatchers.eq(Role.SUPER_ADMIN),
                org.mockito.ArgumentMatchers.eq("setting:penalty"),
                org.mockito.ArgumentMatchers.contains("provider_penalty_pct: 30 -> 20"),
                org.mockito.ArgumentMatchers.eq(NOW)
        );
    }
}
