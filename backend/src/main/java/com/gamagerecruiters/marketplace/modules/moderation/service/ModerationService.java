package com.gamagerecruiters.marketplace.modules.moderation.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.DateOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiAssessment;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiModerationScorer;
import com.gamagerecruiters.marketplace.modules.moderation.ai.ModerationThresholds;
import com.gamagerecruiters.marketplace.modules.moderation.domain.AiSignals;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationActionType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;
import com.gamagerecruiters.marketplace.modules.moderation.dto.AiAssistanceView;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ContentExcerpt;
import com.gamagerecruiters.marketplace.modules.moderation.dto.CreateReportRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationInsightsResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationThresholdsView;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ReportAcknowledgementResponse;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationGateway;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationUnavailableException;
import com.gamagerecruiters.marketplace.modules.moderation.repository.ModerationCaseRepository;

/**
 * WP09 moderation core (FR-ADM-005): the reported-content queue, the dashboard, case detail, and HIDE/REJECT decisions.
 * The AI-004 score is advisory — it is attached to a case but never decides; a human moderator always acts (BR-016).
 *
 * <p>Access is enforced at the controller (MODERATOR writes; MODERATOR + SUPER_ADMIN read; report = any signed-in
 * user). This service trusts the resolved {@code actorId} / {@code reporterId} passed in, never a request value.</p>
 */
@Service
public class ModerationService {

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 50;
    static final int LATEST_PENDING_LIMIT = 10;
    static final int DASHBOARD_DAYS = 14;
    static final String ADVISORY_NOTE = "Advisory only — a moderator decides whether to act (BR-016).";
    /**
     * How long a decision-claim is considered genuinely in flight. A claim older than this is treated as abandoned
     * (process crash / interrupted finalize) and may be reconciled by a new decision (F3-R1). Comfortably longer than
     * any single synchronous owning-module take-down.
     */
    static final java.time.Duration CLAIM_TTL = java.time.Duration.ofMinutes(2);

    private static final ZoneId ZONE = ZoneId.of("Asia/Colombo");
    private static final Logger log = LoggerFactory.getLogger(ModerationService.class);

    private final ModerationCaseRepository repository;
    private final MongoTemplate mongoTemplate;
    private final ContentModerationGateway contentGateway;
    private final AiModerationScorer scorer;
    private final Clock clock;
    private final ConcurrentHashMap<String, Object> contentFlagLocks = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ModerationService(ModerationCaseRepository repository, MongoTemplate mongoTemplate,
                             ContentModerationGateway contentGateway, AiModerationScorer scorer) {
        this(repository, mongoTemplate, contentGateway, scorer, Clock.systemUTC());
    }

    ModerationService(ModerationCaseRepository repository, MongoTemplate mongoTemplate,
                      ContentModerationGateway contentGateway, AiModerationScorer scorer, Clock clock) {
        this.repository = repository;
        this.mongoTemplate = mongoTemplate;
        this.contentGateway = contentGateway;
        this.scorer = scorer;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ report (any signed-in user)

    /**
     * Opens a PENDING case for reported content and attaches an advisory AI score. Returns only a reporter-facing
     * acknowledgement (F2) — the internal investigation view is never exposed to the reporter.
     *
     * <p>Eligibility is validated through the owning module <b>before</b> a case is created (F1): a reporter who may not
     * report the content gets 403, a nonexistent reference gets 404, an unsupported content type gets 422, and a
     * transient dependency outage gets 503 — none of which create a case.</p>
     */
    public ReportAcknowledgementResponse report(String reporterId, CreateReportRequest request) {
        ContentType contentType = request.contentType();
        String contentRef = request.contentRef().strip();

        // F1: owning-module authorization gate before any case is created (no side effect — the flag is applied later).
        contentGateway.validateReportEligibility(contentType, contentRef, reporterId);

        if (repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                contentType, contentRef, reporterId, CaseStatus.PENDING).isPresent()) {
            throw alreadyReported();
        }

        // Read-only excerpt for scoring + to resolve the author (target). Best-effort: unavailable -> no score.
        ContentExcerpt excerpt = contentGateway.fetchExcerptForReport(contentType, contentRef);
        String targetId = excerpt != null && excerpt.available() ? excerpt.authorId() : null;

        ModerationCase moderationCase = ModerationCase.open(contentType, contentRef, targetId, reporterId,
                FlagSource.USER_REPORT, request.reason().strip(), trimToNull(request.reporterNote()), clock.instant());

        if (excerpt != null && excerpt.available() && excerpt.excerpt() != null && !excerpt.excerpt().isBlank()) {
            AiAssessment assessment = scorer.score(excerpt.excerpt(), contentType);
            if (assessment.scored()) {
                ModerationThresholds thresholds = scorer.thresholds();
                if (thresholds == null) {
                    thresholds = new ModerationThresholds(0.60, 0.85);
                }
                String riskLevel = thresholds.isHighRisk(assessment.score()) ? "HIGH_RISK"
                        : (thresholds.isFlagged(assessment.score()) ? "FLAG" : "SAFE");
                String category = assessment.signals() == null ? null : assessment.signals().intentLabel();
                moderationCase.attachAiAssessment(assessment.score(), riskLevel, category,
                        assessment.signals(), assessment.path());
            }
        }

        ModerationCase saved;
        try {
            saved = repository.insert(moderationCase);
        } catch (DuplicateKeyException ex) {
            // Partial unique index (one open case per content + reporter) — concurrent duplicate report.
            throw alreadyReported();
        }

        // F6-R1 / F6-R2 / F6-R3: flag the owning content ONLY after the case is durably stored, serialized per content
        // key so it cannot interleave with a concurrent REJECT's count-and-clear.
        try {
            synchronized (contentFlagLock(contentType, contentRef)) {
                contentGateway.flagReportedContent(contentType, contentRef);
            }
        } catch (RuntimeException ex) {
            Query conditionalDelete = Query.query(new Criteria().andOperator(
                    Criteria.where("_id").is(saved.getId()),
                    Criteria.where("status").is(CaseStatus.PENDING),
                    Criteria.where("pendingAction").isNull()
            ));
            mongoTemplate.remove(conditionalDelete, ModerationCase.class);
            log.warn("event=MODERATION_REPORT_FLAG_FAILED caseId={} contentType={} cause={} — conditional rollback attempted",
                    saved.getId(), contentType, ex.getClass().getSimpleName());
            throw new ContentModerationUnavailableException(
                    "Could not record this report right now. Please try again.");
        }

        log.info("event=MODERATION_REPORTED caseId={} contentType={} reporterId={} aiScored={}",
                saved.getId(), contentType, reporterId, saved.getAiScore() != null);
        return ReportAcknowledgementResponse.of(saved.getId(), saved.getStatus(), saved.getCreatedAt());
    }

    // ------------------------------------------------------------------ queue (MODERATOR / SUPER_ADMIN read)

    public ModerationPageResponse getQueue(CaseStatus status, ContentType type, Double minScore, String search,
                                           int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        Query query = new Query(filterCriteria(status, type, minScore, search));
        long total = mongoTemplate.count(query, ModerationCase.class);
        query.with(PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id"))));
        List<ModerationCase> cases = mongoTemplate.find(query, ModerationCase.class);

        List<ModerationCaseResponse> content = cases.stream().map(this::toRow).toList();
        int totalPages = (int) Math.ceil((double) total / safeSize);
        return new ModerationPageResponse(content, safePage, safeSize, total, totalPages, thresholdsView());
    }

    /**
     * The flagged WP06 message items of the reported-content queue (MODERATOR / SUPER_ADMIN). Delegates to the WP06
     * public facade through the gateway; {@code flagSource} and {@code status} are optional filters (null = all),
     * newest-flag-first. Count-only callers pass {@code size = 1} and read {@code totalElements()}.
     */
    public com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse listFlaggedMessages(
            com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource flagSource,
            com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus status,
            int page, int size) {
        return contentGateway.listFlaggedMessages(flagSource, status, page, size);
    }

    /** The effective AI thresholds, exposed so every moderation screen classifies scores with the same policy (F8). */
    private ModerationThresholdsView thresholdsView() {
        ModerationThresholds t = scorer.thresholds();
        return new ModerationThresholdsView(t.flag(), t.highRisk());
    }

    // ------------------------------------------------------------------ detail

    public ModerationCaseDetailResponse getDetail(String id) {
        ModerationCase moderationCase = findCase(id);
        ContentExcerpt excerpt = contentGateway.fetchExcerpt(moderationCase.getContentType(),
                moderationCase.getContentRef());
        return toDetail(moderationCase, excerpt);
    }

    // ------------------------------------------------------------------ decision (MODERATOR write)

    /**
     * Records a moderator's HIDE/REJECT decision (F3 — concurrency-safe). A decision proceeds in three durable steps so
     * that a losing decision can never take down content and the final case status always matches real content
     * visibility:
     *
     * <ol>
     *   <li><b>Claim</b> — the case is marked as being decided and saved with an optimistic, version-guarded write.
     *       Of several concurrent HIDE/REJECT decisions only one wins this save; the rest get 409 <em>before</em> any
     *       owning-module mutation.</li>
     *   <li><b>Apply</b> — only the winner mutates the owning module (HIDE); on failure the claim is released and the
     *       case returns to a clean PENDING (content was not taken down). On success {@code ownerActionApplied} is
     *       persisted, so a crash before step 3 is recoverable.</li>
     *   <li><b>Finalize</b> — the case is moved to its terminal HIDDEN/REJECTED status.</li>
     * </ol>
     */
    public ModerationCaseDetailResponse decide(String moderatorId, String id, ModerationDecisionRequest request) {
        ModerationCase moderationCase = findCase(id);
        if (moderationCase.getStatus() != CaseStatus.PENDING) {
            throw notPending(moderationCase.getStatus());
        }

        // A claim is in place (another decision is deciding, or a previous one was interrupted). F3-R1: distinguish an
        // ACTIVE claim (reject) from an ABANDONED/interrupted one (reconcile), so a crash can never lock a case forever.
        if (moderationCase.getPendingAction() != null) {
            // A HIDE whose take-down is already durably recorded only needs finalizing — always safe, no staleness wait.
            if (moderationCase.isOwnerActionApplied()
                    && moderationCase.getPendingAction() == ModerationActionType.HIDE) {
                log.info("event=MODERATION_DECISION_RECOVERED caseId={} action=HIDE applied=true",
                        moderationCase.getId());
                return finalize(moderationCase, CaseStatus.HIDDEN, ModerationActionType.HIDE);
            }
            // Otherwise the claim is either genuinely in flight (fresh) or abandoned (stale).
            if (isClaimActive(moderationCase)) {
                throw decisionInProgress();
            }
            return recoverAbandonedClaim(moderationCase);
        }

        ModerationActionType action = request.action();
        String note = request.note().strip();

        // Step 1 — durable, version-guarded claim. A concurrent claim loses here, before any owning-module mutation.
        moderationCase.claim(action, moderatorId, request.reason(), note, clock.instant());
        ModerationCase claimed = claim(moderationCase);

        if (action == ModerationActionType.REJECT) {
            return finalize(claimed, CaseStatus.REJECTED, ModerationActionType.REJECT);
        }

        // Step 2 — HIDE: mutate the owning module. On failure, keep the HIDE claim in place (F3-R3) so an
        // ambiguous owning-module outcome cannot be overwritten by a subsequent REJECT; recovery reconciles it.
        contentGateway.hide(claimed.getContentType(), claimed.getContentRef(), moderatorId, request.reason(), note);
        // Durable: record the take-down succeeded before finalizing, so a crash now is recoverable (never re-applied).
        claimed.markOwnerActionApplied();
        ModerationCase applied = persist(claimed);

        // Step 3 — finalize.
        return finalize(applied, CaseStatus.HIDDEN, ModerationActionType.HIDE);
    }

    /** Terminal finalize + reject side-effect + audit, shared by the happy path and the recovery path. */
    private ModerationCaseDetailResponse finalize(ModerationCase claimed, CaseStatus newStatus,
                                                  ModerationActionType action) {
        claimed.finalizeDecision(newStatus, clock.instant());
        ModerationCase saved = persist(claimed);

        if (action == ModerationActionType.REJECT) {
            // F6 / F6-R2 / F6-R3: Serialize flag reconciliation per content key so concurrent report()/REJECT
            // operations cannot interleave between count and flag mutation.
            long remainingPending;
            synchronized (contentFlagLock(saved.getContentType(), saved.getContentRef())) {
                remainingPending = repository.countByContentTypeAndContentRefAndStatus(
                        saved.getContentType(), saved.getContentRef(), CaseStatus.PENDING);
                long hiddenDecisions = repository.countByContentTypeAndContentRefAndStatus(
                        saved.getContentType(), saved.getContentRef(), CaseStatus.HIDDEN);
                if (remainingPending == 0 && hiddenDecisions == 0) {
                    contentGateway.onReject(saved.getContentType(), saved.getContentRef());
                    long postClearPending = repository.countByContentTypeAndContentRefAndStatus(
                            saved.getContentType(), saved.getContentRef(), CaseStatus.PENDING);
                    if (postClearPending > 0) {
                        try {
                            contentGateway.flagReportedContent(saved.getContentType(), saved.getContentRef());
                            // Re-check in case the newly detected pending report was itself rejected before re-flagging.
                            long finalPending = repository.countByContentTypeAndContentRefAndStatus(
                                    saved.getContentType(), saved.getContentRef(), CaseStatus.PENDING);
                            if (finalPending == 0) {
                                contentGateway.onReject(saved.getContentType(), saved.getContentRef());
                            }
                        } catch (RuntimeException ex) {
                            log.warn("event=MODERATION_REFLAG_FAILED caseId={} contentType={} cause={}",
                                    saved.getId(), saved.getContentType(), ex.getClass().getSimpleName());
                        }
                    }
                }
            }
            log.info("event=MODERATION_REPORT_NOT_UPHELD caseId={} reporterId={} contentType={} remainingPending={}",
                    saved.getId(), saved.getReporterId(), saved.getContentType(), remainingPending);
        }

        // Audit: actor, action -> terminal status, recorded on the case itself and in the structured log (never content).
        log.info("event=MODERATION_DECISION caseId={} action={} after={} actorId={}",
                saved.getId(), action, newStatus, saved.getDecisionBy());

        ContentExcerpt excerpt = contentGateway.fetchExcerpt(saved.getContentType(), saved.getContentRef());
        return toDetail(saved, excerpt);
    }

    private Object contentFlagLock(ContentType contentType, String contentRef) {
        return contentFlagLocks.computeIfAbsent(contentType + ":" + contentRef, k -> new Object());
    }

    /** Persists a version-guarded claim; a concurrent decision losing the race surfaces as a 409. */
    private ModerationCase claim(ModerationCase moderationCase) {
        try {
            return repository.save(moderationCase);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            throw decisionInProgress();
        }
    }

    /** Releases a failed HIDE claim so the (un-hidden) case returns to a clean PENDING. Best-effort. */
    private void releaseClaim(ModerationCase moderationCase) {
        moderationCase.releaseClaim();
        try {
            repository.save(moderationCase);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            log.warn("event=MODERATION_CLAIM_RELEASE_CONFLICT caseId={}", moderationCase.getId());
        }
    }

    /** A claim is "active" (a decision is genuinely in flight) only while it is newer than {@link #CLAIM_TTL}. */
    private boolean isClaimActive(ModerationCase moderationCase) {
        Instant claimedAt = moderationCase.getClaimedAt();
        return claimedAt != null && claimedAt.isAfter(clock.instant().minus(CLAIM_TTL));
    }

    /**
     * Reconciles an abandoned/interrupted claim (F3-R1), preserving the original moderator attribution and the
     * optimistic lock. A HIDE whose take-down is not yet durably recorded is re-driven idempotently — hiding
     * already-hidden content is a no-op in the owning module, so no duplicate side effect occurs — before the case is
     * finalized. A REJECT simply finalizes. If the owning module cannot be reconciled now, the claim is released back
     * to a clean PENDING so the case is never permanently locked and a fresh decision can retry.
     */
    private ModerationCaseDetailResponse recoverAbandonedClaim(ModerationCase moderationCase) {
        ModerationActionType action = moderationCase.getPendingAction();
        log.warn("event=MODERATION_CLAIM_RECOVERED caseId={} action={} actorId={} ownerApplied={} claimedAt={}",
                moderationCase.getId(), action, moderationCase.getDecisionBy(),
                moderationCase.isOwnerActionApplied(), moderationCase.getClaimedAt());

        // F3-R2: Acquire exclusive, version-guarded recovery ownership BEFORE re-executing any owning-module action.
        // Concurrent recovery attempts or a slow original operation will lose on @Version save with 409.
        moderationCase.refreshClaimForRecovery(clock.instant());
        ModerationCase recovered = claim(moderationCase);

        if (action == ModerationActionType.HIDE && !recovered.isOwnerActionApplied()) {
            // Re-drive idempotently under the ORIGINAL moderator, reason, and note.
            // If this fails, keep the claim in place (do NOT release to PENDING) because the owning-module
            // outcome may be ambiguous until reconciled.
            contentGateway.hide(recovered.getContentType(), recovered.getContentRef(),
                    recovered.getDecisionBy(), recovered.getPendingReason(), recovered.getDecisionNote());
            recovered.markOwnerActionApplied();
            recovered = persist(recovered);
        }

        CaseStatus terminal = action == ModerationActionType.HIDE ? CaseStatus.HIDDEN : CaseStatus.REJECTED;
        return finalize(recovered, terminal, action);
    }

    // ------------------------------------------------------------------ dashboard

    public ModerationDashboardResponse dashboard() {
        Instant now = clock.instant();
        ModerationThresholds thresholds = scorer.thresholds();

        long pendingCount = mongoTemplate.count(statusQuery(CaseStatus.PENDING), ModerationCase.class);
        long flaggedByAi = mongoTemplate.count(
                new Query(Criteria.where("aiScore").gte(thresholds.flag())), ModerationCase.class);

        // Flagged WP06 messages (all sources/statuses) via the messaging facade. Best-effort: a WP06 outage must not
        // blank the whole moderation dashboard, so a failure degrades this one tile with flaggedMessagesAvailable=false.
        long flaggedMessages;
        boolean flaggedMessagesAvailable;
        try {
            flaggedMessages = contentGateway.countFlaggedMessages();
            flaggedMessagesAvailable = true;
        } catch (RuntimeException ex) {
            log.warn("event=MODERATION_FLAGGED_MESSAGE_COUNT_UNAVAILABLE cause={}", ex.getClass().getSimpleName());
            flaggedMessages = 0;
            flaggedMessagesAvailable = false;
        }

        Instant weekStart = startOfWeek(now);
        long hiddenThisWeek = mongoTemplate.count(decidedSinceQuery(CaseStatus.HIDDEN, weekStart), ModerationCase.class);
        long rejectedThisWeek = mongoTemplate.count(decidedSinceQuery(CaseStatus.REJECTED, weekStart),
                ModerationCase.class);

        List<ModerationDashboardResponse.DayCount> reportsPerDay = perDay(new Criteria(), "createdAt", now);
        List<ModerationDashboardResponse.ReasonCount> reportsByReason = byReason(new Criteria());

        Query latest = statusQuery(CaseStatus.PENDING)
                .with(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id")))
                .limit(LATEST_PENDING_LIMIT);
        List<ModerationCaseResponse> latestPending = mongoTemplate.find(latest, ModerationCase.class).stream()
                .map(this::toRow).toList();

        return new ModerationDashboardResponse(pendingCount, flaggedByAi, flaggedMessages, flaggedMessagesAvailable,
                hiddenThisWeek, rejectedThisWeek,
                reportsPerDay, reportsByReason, latestPending,
                new ModerationThresholdsView(thresholds.flag(), thresholds.highRisk()));
    }

    private static long count(Document doc) {
        Object value = doc.get("count");
        return value instanceof Number n ? n.longValue() : 0L;
    }

    // ------------------------------------------------------------------ mapping

    private ModerationCaseResponse toRow(ModerationCase c) {
        ContentExcerpt excerpt = contentGateway.fetchExcerpt(c.getContentType(), c.getContentRef());
        return new ModerationCaseResponse(c.getId(), c.getContentType(), c.getContentRef(), excerpt,
                c.getReporterId(), c.getFlagSource(), c.getReason(), c.getAiScore(), c.getStatus(),
                c.getDecisionBy(), c.getDecisionAt(), c.getCreatedAt());
    }

    private ModerationCaseDetailResponse toDetail(ModerationCase c, ContentExcerpt excerpt) {
        long previousInfractions = c.getTargetId() == null ? 0
                : repository.countByTargetIdAndStatus(c.getTargetId(), CaseStatus.HIDDEN);
        return new ModerationCaseDetailResponse(c.getId(), c.getContentType(), c.getContentRef(), c.getTargetId(),
                excerpt, aiAssistance(c), c.getReporterId(), c.getFlagSource(), c.getReason(), c.getReporterNote(),
                c.getStatus(), c.getDecisionBy(), c.getDecisionAt(), c.getDecisionNote(), previousInfractions,
                c.getCreatedAt());
    }

    private AiAssistanceView aiAssistance(ModerationCase c) {
        if (c.getAiScore() == null) {
            return new AiAssistanceView(false, null, null, null, false, List.of(), false, false, ADVISORY_NOTE);
        }
        ModerationThresholds thresholds = scorer.thresholds();
        AiSignals signals = c.getAiSignals();
        boolean flagged = thresholds.isFlagged(c.getAiScore());
        boolean highRisk = thresholds.isHighRisk(c.getAiScore());
        String riskLevel = c.getRiskLevel() != null ? c.getRiskLevel()
                : (highRisk ? "HIGH_RISK" : (flagged ? "FLAG" : "SAFE"));
        String category = c.getCategory() != null ? c.getCategory()
                : (signals == null ? null : signals.intentLabel());
        return new AiAssistanceView(
                true,
                c.getAiScore(),
                signals == null ? null : signals.intentLabel(),
                signals == null ? null : signals.intentConfidence(),
                signals != null && signals.regexMatched(),
                signals == null ? List.of() : signals.matchedPatterns(),
                flagged,
                highRisk,
                ADVISORY_NOTE,
                riskLevel,
                category,
                c.getAiPath(),
                signals == null ? null : signals.modelScore(),
                signals == null ? null : signals.regexScore(),
                signals == null ? List.of() : signals.regexHits());
    }

    // ------------------------------------------------------------------ helpers

    private ModerationCase persist(ModerationCase moderationCase) {
        try {
            return repository.save(moderationCase);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            throw new ResourceConflictException("MODERATION_CASE_CONFLICT",
                    "This case was changed by another request at the same time. Please reload it and try again");
        }
    }

    private ModerationCase findCase(String id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("MODERATION_CASE_NOT_FOUND", "Moderation case not found"));
    }

    private static Query statusQuery(CaseStatus status) {
        return new Query(Criteria.where("status").is(status.name()));
    }

    private static Query decidedSinceQuery(CaseStatus status, Instant since) {
        return new Query(Criteria.where("status").is(status.name()).and("decisionAt").gte(since));
    }

    private Instant startOfWeek(Instant now) {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        LocalDate monday = today.with(DayOfWeek.MONDAY);
        return monday.atStartOfDay(ZONE).toInstant();
    }

    private static ResourceConflictException alreadyReported() {
        return new ResourceConflictException("MODERATION_ALREADY_REPORTED",
                "You already have an open report on this content");
    }

    private static ResourceConflictException notPending(CaseStatus status) {
        return new ResourceConflictException("MODERATION_CASE_NOT_PENDING",
                "This case has already been decided (" + status + ")");
    }

    private static ResourceConflictException decisionInProgress() {
        return new ResourceConflictException("MODERATION_DECISION_IN_PROGRESS",
                "This case is being decided by another request. Please reload it and try again");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Rows for the CSV export, same filters as the queue, capped. Source-limited when the cap is reached. */
    public List<ModerationCase> casesForExport(CaseStatus status, ContentType type, Double minScore, String search,
                                               int limit) {
        Query query = new Query(filterCriteria(status, type, minScore, search))
                .with(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id")))
                .limit(limit);
        return mongoTemplate.find(query, ModerationCase.class);
    }

    /** The shared status/type/score/search filter for the queue, the export and the insights, so all three agree. */
    private static Criteria filterCriteria(CaseStatus status, ContentType type, Double minScore, String search) {
        Criteria criteria = new Criteria();
        if (status != null) {
            criteria.and("status").is(status.name());
        }
        if (type != null) {
            criteria.and("contentType").is(type.name());
        }
        if (minScore != null) {
            criteria.and("aiScore").gte(minScore);
        }
        if (search != null && !search.isBlank()) {
            String quoted = java.util.regex.Pattern.quote(search.strip());
            criteria.orOperator(
                    Criteria.where("contentRef").regex(quoted, "i"),
                    Criteria.where("reporterId").regex(quoted, "i"),
                    Criteria.where("reason").regex(quoted, "i"));
        }
        return criteria;
    }

    // ------------------------------------------------------------------ per-status insights (Reported-content tabs)

    /**
     * Per-status insights for one Reported-content tab (FR-ADM-005): the by-reason breakdown and the 14-day trend for
     * the cases matching {@code status} and the same type/score/search filters as the queue, aggregated in MongoDB. The
     * trend uses {@code createdAt} for PENDING (when the report arrived) and {@code decisionAt} for HIDDEN / REJECTED
     * (when the moderator acted). Real data only: an empty tab yields a zero total, an empty by-reason list and a
     * zero-filled trend.
     */
    public ModerationInsightsResponse insights(CaseStatus status, ContentType type, Double minScore, String search) {
        Criteria base = filterCriteria(status, type, minScore, search);
        long total = mongoTemplate.count(new Query(base), ModerationCase.class);

        String dateField = status == CaseStatus.HIDDEN || status == CaseStatus.REJECTED ? "decisionAt" : "createdAt";
        List<ModerationDashboardResponse.DayCount> perDay = perDay(base, dateField, clock.instant());
        List<ModerationDashboardResponse.ReasonCount> byReason = byReason(base);

        return new ModerationInsightsResponse(status == null ? null : status.name(), total, perDay, byReason);
    }

    /** Case counts grouped by reason over {@code base} (aggregated in MongoDB), most-cited first. */
    private List<ModerationDashboardResponse.ReasonCount> byReason(Criteria base) {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(base),
                Aggregation.group("reason").count().as("count"),
                Aggregation.sort(Sort.by(Sort.Order.desc("count"))));
        List<ModerationDashboardResponse.ReasonCount> result = new ArrayList<>();
        for (Document doc : mongoTemplate.aggregate(aggregation, ModerationCase.COLLECTION, Document.class)
                .getMappedResults()) {
            Object reason = doc.get("_id");
            result.add(new ModerationDashboardResponse.ReasonCount(
                    reason == null ? "UNSPECIFIED" : reason.toString(), count(doc)));
        }
        return result;
    }

    /**
     * Daily counts for the last {@link #DASHBOARD_DAYS} days over {@code dateField}, restricted to {@code base} and the
     * window, grouped server-side in Asia/Colombo and zero-filled in app so empty days still appear.
     */
    private List<ModerationDashboardResponse.DayCount> perDay(Criteria base, String dateField, Instant now) {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        LocalDate firstDay = today.minusDays(DASHBOARD_DAYS - 1L);
        Instant from = firstDay.atStartOfDay(ZONE).toInstant();

        Criteria windowed = new Criteria().andOperator(base, Criteria.where(dateField).gte(from));
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(windowed),
                Aggregation.project().and(
                        DateOperators.DateToString.dateOf(dateField).toString("%Y-%m-%d")
                                .withTimezone(DateOperators.Timezone.valueOf(ZONE.getId()))).as("day"),
                Aggregation.group("day").count().as("count"));

        Map<LocalDate, Long> counts = new LinkedHashMap<>();
        for (int i = 0; i < DASHBOARD_DAYS; i++) {
            counts.put(firstDay.plusDays(i), 0L);
        }
        for (Document doc : mongoTemplate.aggregate(aggregation, ModerationCase.COLLECTION, Document.class)
                .getMappedResults()) {
            Object day = doc.get("_id");
            if (day == null) {
                continue;
            }
            counts.computeIfPresent(LocalDate.parse(day.toString()), (k, v) -> v + count(doc));
        }
        List<ModerationDashboardResponse.DayCount> result = new ArrayList<>();
        counts.forEach((day, count) -> result.add(new ModerationDashboardResponse.DayCount(day, count)));
        return result;
    }
}
