package com.gamagerecruiters.marketplace.modules.admin.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditAction;
import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.domain.PlatformSetting;
import com.gamagerecruiters.marketplace.modules.admin.dto.PlatformSettingAuditHistoryResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.PlatformSettingsGroupResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.PlatformSettingsGroupResponse.PlatformSettingDto;
import com.gamagerecruiters.marketplace.modules.admin.dto.UpdatePlatformSettingsRequest;
import com.gamagerecruiters.marketplace.modules.admin.repository.PlatformSettingRepository;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

/**
 * Service managing platform canonical settings (FR-ADM-008).
 * SUPER_ADMIN only for mutations. Seeded on startup with SRS defaults.
 *
 * <p><b>Important honesty:</b> storing a value here does not change any other module's runtime
 * behavior. The screen manages the canonical configuration; enforcement by each owning module
 * is separate and out of scope.</p>
 */
@Service
public class PlatformSettingsService {

    private static final Logger log = LoggerFactory.getLogger(PlatformSettingsService.class);

    public static final String GROUP_BOOKING = "booking";
    public static final String GROUP_CANCELLATION = "cancellation";
    public static final String GROUP_CUSTOMER = "customer";
    public static final String GROUP_DISPUTE = "dispute";
    public static final String GROUP_PENALTY = "penalty";

    public static final Set<String> ALLOWED_GROUPS = Set.of(
            GROUP_BOOKING,
            GROUP_CANCELLATION,
            GROUP_CUSTOMER,
            GROUP_DISPUTE,
            GROUP_PENALTY
    );

    private final PlatformSettingRepository repository;
    private final AdminAuditLogService auditLogService;
    private final MongoTemplate mongoTemplate;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public PlatformSettingsService(PlatformSettingRepository repository,
                                   AdminAuditLogService auditLogService,
                                   MongoTemplate mongoTemplate,
                                   ObjectProvider<MongoTransactionManager> transactionManager) {
        this(repository, auditLogService, mongoTemplate, transactionTemplate(transactionManager.getIfAvailable()), Clock.systemUTC());
    }

    public PlatformSettingsService(PlatformSettingRepository repository,
                                   AdminAuditLogService auditLogService,
                                   MongoTemplate mongoTemplate) {
        this(repository, auditLogService, mongoTemplate, (TransactionOperations) null, Clock.systemUTC());
    }

    public PlatformSettingsService(PlatformSettingRepository repository,
                                   AdminAuditLogService auditLogService,
                                   MongoTemplate mongoTemplate,
                                   Clock clock) {
        this(repository, auditLogService, mongoTemplate, (TransactionOperations) null, clock);
    }

    public PlatformSettingsService(PlatformSettingRepository repository,
                                   AdminAuditLogService auditLogService,
                                   MongoTemplate mongoTemplate,
                                   TransactionOperations transactions,
                                   Clock clock) {
        this.repository = repository;
        this.auditLogService = auditLogService;
        this.mongoTemplate = mongoTemplate;
        this.transactions = transactions;
        this.clock = clock;
    }

    private static TransactionOperations transactionTemplate(MongoTransactionManager manager) {
        return manager == null ? null : new TransactionTemplate(manager);
    }

    /**
     * Seeds default configuration keys on startup if missing.
     */
    public void seedDefaults() {
        Instant now = clock.instant();
        List<PlatformSetting> defaults = List.of(
                // Booking
                new PlatformSetting("min_booking_notice_hours", 3, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("provider_response_cutoff_hours", 1, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("default_buffer_minutes", 30, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("max_reschedules_per_booking", 2, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("max_series_occurrences", 8, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("max_series_length_months", 3, "INTEGER", GROUP_BOOKING, "system", now, 1L),
                new PlatformSetting("provider_confirmation_window_hours", 12, "INTEGER", GROUP_BOOKING, "system", now, 1L),

                // Cancellation
                new PlatformSetting("refund_full_pct", 100, "PERCENTAGE", GROUP_CANCELLATION, "system", now, 1L),
                new PlatformSetting("refund_partial_pct", 50, "PERCENTAGE", GROUP_CANCELLATION, "system", now, 1L),
                new PlatformSetting("refund_none_pct", 0, "PERCENTAGE", GROUP_CANCELLATION, "system", now, 1L),
                new PlatformSetting("provider_cancellation_refund_pct", 100, "PERCENTAGE", GROUP_CANCELLATION, "system", now, 1L),
                new PlatformSetting("repeat_cancellation_threshold", 3, "INTEGER", GROUP_CANCELLATION, "system", now, 1L),

                // Customer
                new PlatformSetting("auto_confirm_completion_hours", 48, "INTEGER", GROUP_CUSTOMER, "system", now, 1L),
                new PlatformSetting("review_window_days", 14, "INTEGER", GROUP_CUSTOMER, "system", now, 1L),

                // Dispute
                new PlatformSetting("dispute_raise_window_hours", 72, "INTEGER", GROUP_DISPUTE, "system", now, 1L),
                new PlatformSetting("no_show_report_delay_hours", 2, "INTEGER", GROUP_DISPUTE, "system", now, 1L),
                new PlatformSetting("dispute_response_period_hours", 72, "INTEGER", GROUP_DISPUTE, "system", now, 1L),
                new PlatformSetting("dispute_appeal_window_hours", 48, "INTEGER", GROUP_DISPUTE, "system", now, 1L),

                // Penalty
                new PlatformSetting("provider_penalty_pct", 30, "PERCENTAGE", GROUP_PENALTY, "system", now, 1L)
        );

        int seeded = 0;
        for (PlatformSetting def : defaults) {
            if (repository.findByKey(def.getKey()).isEmpty()) {
                repository.save(def);
                seeded++;
            }
        }
        if (mongoTemplate != null) {
            Map<String, Map<String, Object>> defaultsByGroup = new LinkedHashMap<>();
            for (PlatformSetting def : defaults) {
                defaultsByGroup.computeIfAbsent(def.getGroup(), k -> new LinkedHashMap<>())
                        .put(def.getKey(), def.getValue());
            }
            for (String grp : ALLOWED_GROUPS) {
                mongoTemplate.upsert(
                        Query.query(Criteria.where("_id").is(grp)),
                        new Update()
                                .setOnInsert("version", 1L)
                                .setOnInsert("updatedAt", now)
                                .setOnInsert("updatedBy", "system")
                                .setOnInsert("values", defaultsByGroup.getOrDefault(grp, Map.of())),
                        SETTINGS_GROUPS_COLLECTION
                );
            }
        }
        if (seeded > 0) {
            log.info("event=PLATFORM_SETTINGS_SEEDED seededKeysCount={}", seeded);
        }
    }

    public Map<String, PlatformSettingsGroupResponse> getAllGrouped() {
        Map<String, PlatformSettingsGroupResponse> result = new LinkedHashMap<>();
        for (String group : List.of(GROUP_BOOKING, GROUP_CANCELLATION, GROUP_CUSTOMER, GROUP_DISPUTE, GROUP_PENALTY)) {
            result.put(group, getGroup(group));
        }
        return result;
    }

    public static final String SETTINGS_GROUPS_COLLECTION = "settings_groups";

    public PlatformSettingsGroupResponse getGroup(String group) {
        String normalized = normalizeGroup(group);
        List<PlatformSetting> settings = repository.findByGroupOrderByKeyAsc(normalized);
        if (settings.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SETTINGS_GROUP_NOT_FOUND", "No settings found for group " + group);
        }

        long maxVersion = settings.stream().mapToLong(PlatformSetting::getVersion).max().orElse(1L);
        long groupVersion = maxVersion;
        Map<String, Object> docValues = null;
        Instant docUpdatedAt = null;
        String docUpdatedBy = null;
        if (mongoTemplate != null) {
            org.bson.Document groupDoc = mongoTemplate.findById(normalized, org.bson.Document.class, SETTINGS_GROUPS_COLLECTION);
            if (groupDoc != null) {
                if (groupDoc.get("version") instanceof Number n) {
                    groupVersion = Math.max(maxVersion, n.longValue());
                }
                if (groupDoc.get("values") instanceof Map<?, ?> rawMap) {
                    docValues = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                        if (entry.getKey() != null) {
                            docValues.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                    }
                }
                if (groupDoc.get("updatedAt") instanceof Instant inst) {
                    docUpdatedAt = inst;
                } else if (groupDoc.get("updatedAt") instanceof java.util.Date d) {
                    docUpdatedAt = d.toInstant();
                }
                if (groupDoc.get("updatedBy") instanceof String s && !s.isBlank()) {
                    docUpdatedBy = s;
                }
            } else {
                Map<String, Object> initialValues = new LinkedHashMap<>();
                for (PlatformSetting s : settings) {
                    initialValues.put(s.getKey(), s.getValue());
                }
                mongoTemplate.upsert(
                        Query.query(Criteria.where("_id").is(normalized)),
                        new Update()
                                .setOnInsert("version", maxVersion)
                                .setOnInsert("updatedAt", clock.instant())
                                .setOnInsert("updatedBy", "system")
                                .setOnInsert("values", initialValues),
                        SETTINGS_GROUPS_COLLECTION
                );
            }
        }
        long effectiveVersion = groupVersion;

        Instant latestUpdated = docUpdatedAt != null ? docUpdatedAt : settings.stream()
                .map(PlatformSetting::getUpdatedAt)
                .filter(t -> t != null)
                .max(Instant::compareTo)
                .orElse(clock.instant());
        String lastUpdatedBy = docUpdatedBy != null ? docUpdatedBy : settings.stream()
                .filter(s -> s.getUpdatedAt() != null && s.getUpdatedAt().equals(latestUpdated))
                .map(PlatformSetting::getUpdatedBy)
                .findFirst()
                .orElse("system");

        Map<String, Object> values = new LinkedHashMap<>();
        List<PlatformSettingDto> dtos = new ArrayList<>();
        for (PlatformSetting s : settings) {
            Object effectiveVal = (docValues != null && docValues.containsKey(s.getKey()))
                    ? docValues.get(s.getKey())
                    : s.getValue();
            values.put(s.getKey(), effectiveVal);
            dtos.add(new PlatformSettingDto(
                    s.getKey(),
                    effectiveVal,
                    s.getValueType(),
                    s.getGroup(),
                    lastUpdatedBy,
                    latestUpdated,
                    effectiveVersion
            ));
        }

        return new PlatformSettingsGroupResponse(normalized, effectiveVersion, lastUpdatedBy, latestUpdated, values, dtos);
    }

    public PlatformSettingsGroupResponse updateGroup(String actorId, Role actorRole, String group, UpdatePlatformSettingsRequest request) {
        String normalized = normalizeGroup(group);
        List<PlatformSetting> currentSettings = repository.findByGroupOrderByKeyAsc(normalized);
        if (currentSettings.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SETTINGS_GROUP_NOT_FOUND", "No settings found for group " + group);
        }

        long settingsMaxVersion = currentSettings.stream().mapToLong(PlatformSetting::getVersion).max().orElse(1L);
        long effectiveCurrentVersion = settingsMaxVersion;
        Map<String, Object> currentValues = new LinkedHashMap<>();
        for (PlatformSetting s : currentSettings) {
            currentValues.put(s.getKey(), s.getValue());
        }

        if (mongoTemplate != null) {
            org.bson.Document groupDoc = mongoTemplate.findById(normalized, org.bson.Document.class, SETTINGS_GROUPS_COLLECTION);
            if (groupDoc != null) {
                if (groupDoc.get("version") instanceof Number n) {
                    effectiveCurrentVersion = Math.max(settingsMaxVersion, n.longValue());
                }
                if (groupDoc.get("values") instanceof Map<?, ?> rawMap) {
                    for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                        if (entry.getKey() != null && currentValues.containsKey(String.valueOf(entry.getKey()))) {
                            currentValues.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                    }
                }
            } else {
                mongoTemplate.upsert(
                        Query.query(Criteria.where("_id").is(normalized)),
                        new Update().setOnInsert("version", effectiveCurrentVersion)
                                .setOnInsert("updatedAt", clock.instant())
                                .setOnInsert("updatedBy", "system")
                                .setOnInsert("values", new LinkedHashMap<>(currentValues)),
                        SETTINGS_GROUPS_COLLECTION
                );
            }
        }
        final long finalCurrentVersion = effectiveCurrentVersion;

        if (request.version() == null || !request.version().equals(finalCurrentVersion)) {
            throw new ApiException(HttpStatus.CONFLICT, "SETTINGS_VERSION_CONFLICT",
                    "Settings have been modified by another administrator (version " + finalCurrentVersion + "). Please reload latest settings.");
        }

        Map<String, Object> newValues = request.values();
        if (newValues == null || newValues.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SETTINGS_EMPTY_VALUES", "No settings values provided");
        }

        // Reject unknown setting keys rather than silently ignoring unsupported updates
        Set<String> validGroupKeys = currentSettings.stream()
                .map(PlatformSetting::getKey)
                .collect(java.util.stream.Collectors.toSet());
        for (String key : newValues.keySet()) {
            if (!validGroupKeys.contains(key)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_SETTING_KEY",
                        "Unknown setting key: '" + key + "' is not part of group '" + normalized + "'");
            }
        }

        validateGroupValues(normalized, currentSettings, newValues);

        StringBuilder diff = new StringBuilder("[").append(normalized).append("] ");
        boolean hasChanges = false;
        long nextVersion = finalCurrentVersion + 1;
        Instant now = clock.instant();

        Map<String, Object> updatedValuesMap = new LinkedHashMap<>(currentValues);
        List<PlatformSetting> toSave = new ArrayList<>();
        for (PlatformSetting setting : currentSettings) {
            if (newValues.containsKey(setting.getKey())) {
                Object rawNewVal = newValues.get(setting.getKey());
                Object normalizedNewVal = normalizeValue(setting.getKey(), setting.getValueType(), rawNewVal);
                Object currentVal = currentValues.get(setting.getKey());
                if (!valuesEqual(currentVal, normalizedNewVal)) {
                    if (hasChanges) diff.append("; ");
                    diff.append(setting.getKey()).append(": ").append(currentVal).append(" -> ").append(normalizedNewVal);
                    updatedValuesMap.put(setting.getKey(), normalizedNewVal);
                    setting.setValue(normalizedNewVal);
                    setting.setUpdatedBy(actorId);
                    setting.setUpdatedAt(now);
                    setting.setVersion(nextVersion);
                    toSave.add(setting);
                    hasChanges = true;
                }
            }
        }

        if (!hasChanges) {
            return getGroup(normalized);
        }

        // Build durable audit intent embedded in the exact same single-document atomic write.
        // If findAndModify fails or hits 409 conflict, neither settings nor intent is persisted.
        // If findAndModify succeeds, the durable intent guarantees eventual idempotent audit delivery.
        String intentId = normalized + ":v" + nextVersion;
        org.bson.Document auditIntent = new org.bson.Document()
                .append("intentId", intentId)
                .append("group", normalized)
                .append("version", nextVersion)
                .append("actorId", actorId)
                .append("actorRole", actorRole != null ? actorRole.name() : Role.SUPER_ADMIN.name())
                .append("targetUserId", "setting:" + normalized)
                .append("reason", diff.toString())
                .append("createdAt", now);

        // Single-document atomic optimistic-lock update on settings_groups:
        // MongoDB guarantees single-document atomicity on both standalone and replica-set deployments.
        // The group version, values, and durable audit intent are updated together ONLY when version == finalCurrentVersion;
        // on any failure or concurrent modification, nothing is applied and the version is NOT advanced.
        if (mongoTemplate != null) {
            try {
                Query versionQuery = Query.query(
                        Criteria.where("_id").is(normalized).and("version").is(finalCurrentVersion)
                );
                Update versionUpdate = new Update()
                        .set("version", nextVersion)
                        .set("values", updatedValuesMap)
                        .set("updatedAt", now)
                        .set("updatedBy", actorId)
                        .push("pendingAuditIntents", auditIntent);
                org.bson.Document updatedDoc = mongoTemplate.findAndModify(
                        versionQuery,
                        versionUpdate,
                        FindAndModifyOptions.options().returnNew(true),
                        org.bson.Document.class,
                        SETTINGS_GROUPS_COLLECTION
                );
                if (updatedDoc == null) {
                    throw new ApiException(HttpStatus.CONFLICT, "SETTINGS_VERSION_CONFLICT",
                            "Settings have been modified by another administrator (version " + finalCurrentVersion + "). Please reload latest settings.");
                }
            } catch (ApiException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                if (isConcurrentWriteConflict(ex)) {
                    throw new ApiException(HttpStatus.CONFLICT, "SETTINGS_VERSION_CONFLICT",
                            "Settings have been modified by another administrator. Please reload latest settings.");
                }
                throw ex;
            }

            // Best-effort sync to legacy per-key platform_settings documents after atomic commit
            try {
                repository.saveAll(toSave);
            } catch (RuntimeException syncEx) {
                log.warn("event=PLATFORM_SETTINGS_LEGACY_SYNC_WARN group={} version={} cause={}",
                        normalized, nextVersion, syncEx.getMessage());
            }
        } else {
            repository.saveAll(toSave);
        }

        // Deliver audit idempotently from the durable intent; never revert committed settings on delivery failure.
        deliverAuditIntent(normalized, auditIntent);
        log.info("event=PLATFORM_SETTINGS_SAVED group={} actorId={} version={}", normalized, actorId, nextVersion);

        List<PlatformSettingDto> resultDtos = new ArrayList<>();
        for (PlatformSetting s : currentSettings) {
            resultDtos.add(new PlatformSettingDto(
                    s.getKey(),
                    updatedValuesMap.get(s.getKey()),
                    s.getValueType(),
                    s.getGroup(),
                    actorId,
                    now,
                    nextVersion
            ));
        }
        return new PlatformSettingsGroupResponse(normalized, nextVersion, actorId, now, updatedValuesMap, resultDtos);
    }

    /**
     * Reconciles any durable settings audit intents whose audit record delivery was interrupted or deferred.
     * Safe to invoke concurrently or repeatedly because audit delivery is idempotent by {@code intentId}.
     *
     * @return number of pending intents reconciled in this pass
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${platform.settings.audit-reconcile-ms:60000}")
    public int reconcilePendingAuditIntents() {
        if (mongoTemplate == null) {
            return 0;
        }
        List<org.bson.Document> groupsWithIntents = mongoTemplate.find(
                Query.query(Criteria.where("pendingAuditIntents.0").exists(true)),
                org.bson.Document.class,
                SETTINGS_GROUPS_COLLECTION
        );
        if (groupsWithIntents == null || groupsWithIntents.isEmpty()) {
            return 0;
        }
        int reconciled = 0;
        for (org.bson.Document groupDoc : groupsWithIntents) {
            String grp = groupDoc.getString("_id");
            Object rawIntents = groupDoc.get("pendingAuditIntents");
            if (!(rawIntents instanceof List<?> intents)) {
                continue;
            }
            for (Object item : intents) {
                if (item instanceof org.bson.Document intentDoc && deliverAuditIntent(grp, intentDoc)) {
                    reconciled++;
                }
            }
        }
        return reconciled;
    }

    private boolean deliverAuditIntent(String group, org.bson.Document intentDoc) {
        String intentId = intentDoc.getString("intentId");
        String actorId = intentDoc.getString("actorId");
        String actorRoleStr = intentDoc.getString("actorRole");
        Role actorRole = actorRoleStr != null ? Role.valueOf(actorRoleStr) : Role.SUPER_ADMIN;
        String targetUserId = intentDoc.getString("targetUserId");
        String reason = intentDoc.getString("reason");
        Object rawCreatedAt = intentDoc.get("createdAt");
        Instant createdAt = rawCreatedAt instanceof Instant inst
                ? inst
                : (rawCreatedAt instanceof java.util.Date d ? d.toInstant() : clock.instant());

        try {
            auditLogService.recordSettingsIntentIdempotently(
                    intentId, actorId, actorRole, targetUserId, reason, createdAt);
            if (mongoTemplate != null && group != null && intentId != null) {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(group)),
                        new Update().pull("pendingAuditIntents", new org.bson.Document("intentId", intentId)),
                        SETTINGS_GROUPS_COLLECTION
                );
            }
            return true;
        } catch (Exception auditEx) {
            log.error("event=PLATFORM_SETTINGS_AUDIT_DELIVERY_DEFERRED group={} intentId={} cause={}",
                    group, intentId, auditEx.getMessage());
            return false;
        }
    }

    public List<PlatformSettingAuditHistoryResponse> getHistory(String group) {
        String normalized = normalizeGroup(group);
        Query query = Query.query(Criteria.where("action").is(AdminAuditAction.PLATFORM_SETTINGS_UPDATED)
                .and("targetUserId").is("setting:" + normalized))
                .with(Sort.by(Sort.Direction.DESC, "createdAt"))
                .limit(20);

        List<AdminAuditLog> logs = mongoTemplate.find(query, AdminAuditLog.class);
        return logs.stream()
                .map(l -> new PlatformSettingAuditHistoryResponse(
                        l.getId(),
                        l.getActorId(),
                        l.getCreatedAt(),
                        l.getReason()
                ))
                .toList();
    }

    private void validateGroupValues(String group, List<PlatformSetting> current, Map<String, Object> values) {
        switch (group) {
            case GROUP_BOOKING -> validateBooking(values);
            case GROUP_CANCELLATION -> validateCancellation(values);
            case GROUP_CUSTOMER -> validateCustomer(values);
            case GROUP_DISPUTE -> validateDispute(values);
            case GROUP_PENALTY -> validatePenalty(values);
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTINGS_GROUP", "Unknown group: " + group);
        }
    }

    private void validateBooking(Map<String, Object> values) {
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String key = entry.getKey();
            int val = requireInt(key, entry.getValue());
            if ("max_reschedules_per_booking".equals(key)) {
                if (val < 0) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be non-negative");
                }
            } else {
                if (val <= 0) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a positive integer");
                }
            }
        }
    }

    private void validateCancellation(Map<String, Object> values) {
        if (values.containsKey("provider_cancellation_refund_pct")) {
            int providerPct = requireInt("provider_cancellation_refund_pct", values.get("provider_cancellation_refund_pct"));
            if (providerPct != 100) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LOCKED_SETTING_READONLY",
                        "provider_cancellation_refund_pct is locked and cannot be changed from 100%");
            }
        }
        for (String pctKey : List.of("refund_full_pct", "refund_partial_pct", "refund_none_pct")) {
            if (values.containsKey(pctKey)) {
                int val = requireInt(pctKey, values.get(pctKey));
                if (val < 0 || val > 100) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", pctKey + " must be between 0 and 100");
                }
            }
        }
        if (values.containsKey("repeat_cancellation_threshold")) {
            int threshold = requireInt("repeat_cancellation_threshold", values.get("repeat_cancellation_threshold"));
            if (threshold <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", "repeat_cancellation_threshold must be positive");
            }
        }
    }

    private void validateCustomer(Map<String, Object> values) {
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            int val = requireInt(entry.getKey(), entry.getValue());
            if (val <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", entry.getKey() + " must be positive");
            }
        }
    }

    private void validateDispute(Map<String, Object> values) {
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            int val = requireInt(entry.getKey(), entry.getValue());
            if (val <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", entry.getKey() + " must be positive");
            }
        }
    }

    private void validatePenalty(Map<String, Object> values) {
        if (values.containsKey("provider_penalty_pct")) {
            int val = requireInt("provider_penalty_pct", values.get("provider_penalty_pct"));
            if (val < 0 || val > 100) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", "provider_penalty_pct must be between 0 and 100");
            }
        }
    }

    private void validateAiThresholds(List<PlatformSetting> current, Map<String, Object> values) {
        double flag = values.containsKey("ai_flag_threshold")
                ? requireDouble("ai_flag_threshold", values.get("ai_flag_threshold"))
                : getSettingFromList(current, "ai_flag_threshold", 0.60);

        double highRisk = values.containsKey("ai_high_risk_threshold")
                ? requireDouble("ai_high_risk_threshold", values.get("ai_high_risk_threshold"))
                : getSettingFromList(current, "ai_high_risk_threshold", 0.85);

        if (flag < 0.0 || flag > 1.0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", "ai_flag_threshold must be between 0.00 and 1.00");
        }
        if (highRisk < 0.0 || highRisk > 1.0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", "ai_high_risk_threshold must be between 0.00 and 1.00");
        }
        if (flag >= highRisk) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AI_THRESHOLDS",
                    "ai_flag_threshold (" + flag + ") must be strictly less than ai_high_risk_threshold (" + highRisk + ")");
        }
    }

    private static double getSettingFromList(List<PlatformSetting> list, String key, double defaultVal) {
        return list.stream()
                .filter(s -> s.getKey().equals(key))
                .findFirst()
                .map(s -> {
                    if (s.getValue() instanceof Number n) return n.doubleValue();
                    return Double.parseDouble(String.valueOf(s.getValue()));
                })
                .orElse(defaultVal);
    }

    private static Object normalizeValue(String key, String valueType, Object rawValue) {
        if ("INTEGER".equalsIgnoreCase(valueType) || "PERCENTAGE".equalsIgnoreCase(valueType)) {
            return requireInt(key, rawValue);
        } else if ("DECIMAL".equalsIgnoreCase(valueType)) {
            return requireDouble(key, rawValue);
        }
        return rawValue;
    }

    private static int requireInt(String key, Object obj) {
        if (obj == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " cannot be null");
        }
        java.math.BigDecimal bd;
        try {
            if (obj instanceof java.math.BigDecimal b) {
                bd = b;
            } else if (obj instanceof Double d) {
                if (!Double.isFinite(d)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a finite number");
                }
                bd = java.math.BigDecimal.valueOf(d);
            } else if (obj instanceof Float f) {
                if (!Float.isFinite(f)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a finite number");
                }
                bd = java.math.BigDecimal.valueOf(f.doubleValue());
            } else if (obj instanceof Number n) {
                bd = new java.math.BigDecimal(n.toString());
            } else {
                String s = String.valueOf(obj).trim();
                if ("NaN".equalsIgnoreCase(s) || "Infinity".equalsIgnoreCase(s) || "-Infinity".equalsIgnoreCase(s)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a finite number");
                }
                bd = new java.math.BigDecimal(s);
            }
        } catch (ApiException ae) {
            throw ae;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a valid integer");
        }

        // Reject fractional values without silent truncation
        if (bd.stripTrailingZeros().scale() > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE",
                    key + " must be an exact integer, fractional values are not permitted");
        }

        // Reject out-of-range integer values
        try {
            return bd.intValueExact();
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE",
                    key + " value is out of range for a 32-bit integer");
        }
    }

    private static double requireDouble(String key, Object obj) {
        if (obj == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " cannot be null");
        }
        double val;
        if (obj instanceof Number n) {
            val = n.doubleValue();
        } else {
            String s = String.valueOf(obj).trim();
            if ("NaN".equalsIgnoreCase(s) || "Infinity".equalsIgnoreCase(s) || "-Infinity".equalsIgnoreCase(s)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a finite decimal value");
            }
            try {
                val = Double.parseDouble(s);
            } catch (NumberFormatException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a valid number");
            }
        }
        if (!Double.isFinite(val)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SETTING_VALUE", key + " must be a finite decimal value");
        }
        return val;
    }

    private static boolean valuesEqual(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number na && b instanceof Number nb) {
            return Double.compare(na.doubleValue(), nb.doubleValue()) == 0;
        }
        return String.valueOf(a).equals(String.valueOf(b));
    }

    private static boolean isConcurrentWriteConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao.OptimisticLockingFailureException) {
                return true;
            }
            if (cause instanceof com.mongodb.MongoException mongo
                    && (mongo.getCode() == 112 || mongo.hasErrorLabel("TransientTransactionError"))) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    private static String normalizeGroup(String group) {
        if (group == null || group.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SETTINGS_GROUP_REQUIRED", "Group is required");
        }
        String normalized = group.strip().toLowerCase(Locale.ROOT);
        if (!ALLOWED_GROUPS.contains(normalized)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SETTINGS_GROUP_NOT_FOUND", "Unknown settings group: " + group);
        }
        return normalized;
    }

    // ---------------------------------------------------------------- internal read accessors

    public int getInt(String key, int defaultValue) {
        return readEffectiveValue(key)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::intValue)
                .orElse(defaultValue);
    }

    public double getDouble(String key, double defaultValue) {
        return readEffectiveValue(key)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::doubleValue)
                .orElse(defaultValue);
    }

    public <T> Optional<T> getSetting(String key, Class<T> targetType) {
        return readEffectiveValue(key)
                .filter(targetType::isInstance)
                .map(targetType::cast);
    }

    private Optional<Object> readEffectiveValue(String key) {
        Optional<PlatformSetting> settingOpt = repository.findByKey(key);
        if (settingOpt.isEmpty()) {
            return Optional.empty();
        }
        PlatformSetting setting = settingOpt.get();
        if (mongoTemplate != null && setting.getGroup() != null) {
            org.bson.Document groupDoc = mongoTemplate.findById(
                    setting.getGroup(), org.bson.Document.class, SETTINGS_GROUPS_COLLECTION);
            if (groupDoc != null && groupDoc.get("values") instanceof Map<?, ?> valuesMap
                    && valuesMap.containsKey(key)) {
                return Optional.ofNullable(valuesMap.get(key));
            }
        }
        return Optional.ofNullable(setting.getValue());
    }
}
