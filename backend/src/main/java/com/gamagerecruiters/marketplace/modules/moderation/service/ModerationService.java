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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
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
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationGateway;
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

    private static final ZoneId ZONE = ZoneId.of("Asia/Colombo");
    private static final Logger log = LoggerFactory.getLogger(ModerationService.class);

    private final ModerationCaseRepository repository;
    private final MongoTemplate mongoTemplate;
    private final ContentModerationGateway contentGateway;
    private final AiModerationScorer scorer;
    private final Clock clock;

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

    /** Opens a PENDING case for reported content, attaches an advisory AI score, and returns the created case detail. */
    public ModerationCaseDetailResponse report(String reporterId, CreateReportRequest request) {
        ContentType contentType = request.contentType();
        String contentRef = request.contentRef().strip();

        if (repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                contentType, contentRef, reporterId, CaseStatus.PENDING).isPresent()) {
            throw alreadyReported();
        }

        // Read-only excerpt for scoring + to resolve the author (target). Best-effort: unavailable -> no score.
        ContentExcerpt excerpt = contentGateway.fetchExcerpt(contentType, contentRef);
        String targetId = excerpt.available() ? excerpt.authorId() : null;

        ModerationCase moderationCase = ModerationCase.open(contentType, contentRef, targetId, reporterId,
                FlagSource.USER_REPORT, request.reason().strip(), trimToNull(request.reporterNote()), clock.instant());

        if (excerpt.available() && excerpt.excerpt() != null && !excerpt.excerpt().isBlank()) {
            AiAssessment assessment = scorer.score(excerpt.excerpt(), contentType);
            if (assessment.scored()) {
                moderationCase.attachAiAssessment(assessment.score(), assessment.signals());
            }
        }

        ModerationCase saved;
        try {
            saved = repository.insert(moderationCase);
        } catch (DuplicateKeyException ex) {
            // Partial unique index (one open case per content + reporter) — concurrent duplicate report.
            throw alreadyReported();
        }
        log.info("event=MODERATION_REPORTED caseId={} contentType={} reporterId={} aiScored={}",
                saved.getId(), contentType, reporterId, saved.getAiScore() != null);
        return toDetail(saved, excerpt);
    }

    // ------------------------------------------------------------------ queue (MODERATOR / SUPER_ADMIN read)

    public ModerationPageResponse getQueue(CaseStatus status, ContentType type, Double minScore, String search,
                                           int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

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

        Query query = new Query(criteria);
        long total = mongoTemplate.count(query, ModerationCase.class);
        query.with(PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id"))));
        List<ModerationCase> cases = mongoTemplate.find(query, ModerationCase.class);

        List<ModerationCaseResponse> content = cases.stream().map(this::toRow).toList();
        int totalPages = (int) Math.ceil((double) total / safeSize);
        return new ModerationPageResponse(content, safePage, safeSize, total, totalPages);
    }

    // ------------------------------------------------------------------ detail

    public ModerationCaseDetailResponse getDetail(String id) {
        ModerationCase moderationCase = findCase(id);
        ContentExcerpt excerpt = contentGateway.fetchExcerpt(moderationCase.getContentType(),
                moderationCase.getContentRef());
        return toDetail(moderationCase, excerpt);
    }

    // ------------------------------------------------------------------ decision (MODERATOR write)

    public ModerationCaseDetailResponse decide(String moderatorId, String id, ModerationDecisionRequest request) {
        ModerationCase moderationCase = findCase(id);
        if (moderationCase.getStatus() != CaseStatus.PENDING) {
            throw new ResourceConflictException("MODERATION_CASE_NOT_PENDING",
                    "This case has already been decided (" + moderationCase.getStatus() + ")");
        }

        CaseStatus before = moderationCase.getStatus();
        String note = request.note().strip();
        CaseStatus newStatus;

        if (request.action() == ModerationActionType.HIDE) {
            // Delegate to the owning module FIRST. If it fails, the case is NOT marked HIDDEN (error surfaces).
            contentGateway.hide(moderationCase.getContentType(), moderationCase.getContentRef(), moderatorId,
                    request.reason(), note);
            newStatus = CaseStatus.HIDDEN;
        } else {
            newStatus = CaseStatus.REJECTED;
        }

        moderationCase.decide(newStatus, moderatorId, clock.instant(), note);
        ModerationCase saved = persist(moderationCase);

        if (request.action() == ModerationActionType.REJECT) {
            // Content stays visible; clear a WP06 message flag if one exists (best-effort). The reporter is told it was
            // not upheld — recorded here (no WP06 notification type exists yet).
            contentGateway.onReject(saved.getContentType(), saved.getContentRef());
            log.info("event=MODERATION_REPORT_NOT_UPHELD caseId={} reporterId={} contentType={}",
                    saved.getId(), saved.getReporterId(), saved.getContentType());
        }

        // Audit: actor, before -> after, note is recorded on the case itself and in the structured log (never content).
        log.info("event=MODERATION_DECISION caseId={} action={} before={} after={} actorId={}",
                saved.getId(), request.action(), before, newStatus, moderatorId);

        ContentExcerpt excerpt = contentGateway.fetchExcerpt(saved.getContentType(), saved.getContentRef());
        return toDetail(saved, excerpt);
    }

    // ------------------------------------------------------------------ dashboard

    public ModerationDashboardResponse dashboard() {
        Instant now = clock.instant();
        ModerationThresholds thresholds = scorer.thresholds();

        long pendingCount = mongoTemplate.count(statusQuery(CaseStatus.PENDING), ModerationCase.class);
        long flaggedByAi = mongoTemplate.count(
                new Query(Criteria.where("aiScore").gte(thresholds.flag())), ModerationCase.class);

        Instant weekStart = startOfWeek(now);
        long hiddenThisWeek = mongoTemplate.count(decidedSinceQuery(CaseStatus.HIDDEN, weekStart), ModerationCase.class);
        long rejectedThisWeek = mongoTemplate.count(decidedSinceQuery(CaseStatus.REJECTED, weekStart),
                ModerationCase.class);

        List<ModerationDashboardResponse.DayCount> reportsPerDay = reportsPerDay(now);
        List<ModerationDashboardResponse.ReasonCount> reportsByReason = reportsByReason();

        Query latest = statusQuery(CaseStatus.PENDING)
                .with(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id")))
                .limit(LATEST_PENDING_LIMIT);
        List<ModerationCaseResponse> latestPending = mongoTemplate.find(latest, ModerationCase.class).stream()
                .map(this::toRow).toList();

        return new ModerationDashboardResponse(pendingCount, flaggedByAi, hiddenThisWeek, rejectedThisWeek,
                reportsPerDay, reportsByReason, latestPending);
    }

    private List<ModerationDashboardResponse.DayCount> reportsPerDay(Instant now) {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        LocalDate firstDay = today.minusDays(DASHBOARD_DAYS - 1L);
        Instant from = firstDay.atStartOfDay(ZONE).toInstant();

        Query query = new Query(Criteria.where("createdAt").gte(from));
        List<ModerationCase> recent = mongoTemplate.find(query, ModerationCase.class);

        Map<LocalDate, Long> counts = new LinkedHashMap<>();
        for (int i = 0; i < DASHBOARD_DAYS; i++) {
            counts.put(firstDay.plusDays(i), 0L);
        }
        for (ModerationCase c : recent) {
            if (c.getCreatedAt() == null) {
                continue;
            }
            LocalDate day = c.getCreatedAt().atZone(ZONE).toLocalDate();
            counts.computeIfPresent(day, (k, v) -> v + 1);
        }
        List<ModerationDashboardResponse.DayCount> result = new ArrayList<>();
        counts.forEach((day, count) -> result.add(new ModerationDashboardResponse.DayCount(day, count)));
        return result;
    }

    private List<ModerationDashboardResponse.ReasonCount> reportsByReason() {
        List<ModerationCase> all = mongoTemplate.findAll(ModerationCase.class);
        Map<String, Long> byReason = new LinkedHashMap<>();
        for (ModerationCase c : all) {
            String reason = c.getReason() == null ? "UNSPECIFIED" : c.getReason();
            byReason.merge(reason, 1L, Long::sum);
        }
        return byReason.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> new ModerationDashboardResponse.ReasonCount(e.getKey(), e.getValue()))
                .toList();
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
        return new AiAssistanceView(
                true,
                c.getAiScore(),
                signals == null ? null : signals.intentLabel(),
                signals == null ? null : signals.intentConfidence(),
                signals != null && signals.regexMatched(),
                signals == null ? List.of() : signals.matchedPatterns(),
                thresholds.isFlagged(c.getAiScore()),
                thresholds.isHighRisk(c.getAiScore()),
                ADVISORY_NOTE);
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
        Query query = new Query(criteria)
                .with(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id")))
                .limit(limit);
        return mongoTemplate.find(query, ModerationCase.class);
    }
}
