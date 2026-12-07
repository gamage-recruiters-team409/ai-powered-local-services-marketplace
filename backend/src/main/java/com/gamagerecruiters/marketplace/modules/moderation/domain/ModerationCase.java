package com.gamagerecruiters.marketplace.modules.moderation.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One moderation case (FR-ADM-005) in {@code moderation_cases}. A case is opened by a user report, by the AI scorer, or
 * by the system; it references the reported content by type and id, carries the reporter's reason and the advisory AI
 * score/signals, and records the moderator's decision. The AI score never changes the content — a human decides.
 *
 * <p>Dedupe: one open (PENDING) case per content + reporter, enforced by a partial unique index
 * (contentType + contentRef + reporterId where status = PENDING).</p>
 */
@Document(collection = ModerationCase.COLLECTION)
@CompoundIndexes({
        @CompoundIndex(name = "status_1_createdAt_-1", def = "{'status': 1, 'createdAt': -1}"),
        @CompoundIndex(name = "contentType_1", def = "{'contentType': 1}"),
        @CompoundIndex(name = "aiScore_-1", def = "{'aiScore': -1}")
})
public class ModerationCase {

    public static final String COLLECTION = "moderation_cases";

    @Id
    private String id;

    private ContentType contentType;
    /** Stable reference to the content within its owning module (e.g. the messageId, reviewId or listingId). */
    private String contentRef;
    /** The user who owns / authored the reported content, when known (for previous-infractions counting). */
    private String targetId;

    private String reporterId;
    private FlagSource flagSource;
    /** Reporter-chosen reason / category (free enum string, kept as text so each content type can use its own vocabulary). */
    private String reason;
    private String reporterNote;

    /** Advisory AI risk score 0..1, or null when scoring was disabled, unavailable or failed (queue still works). */
    private Double aiScore;
    private String riskLevel;
    private String category;
    private AiSignals aiSignals;
    /** Scoring provenance: "model" vs "rule-based", or null when unscored. */
    private String aiPath;

    private CaseStatus status;
    private String decisionBy;
    private Instant decisionAt;
    private String decisionNote;

    /**
     * Durable decision-claim (F3). While a decision is in flight the case stays {@link CaseStatus#PENDING} but carries
     * the claimed action; the claim is taken with an optimistic, version-guarded write <b>before</b> any owning-module
     * mutation, so only one of several concurrent HIDE/REJECT decisions can proceed and a losing decision never takes
     * down content. {@code null} when no decision is in progress.
     */
    private ModerationActionType pendingAction;
    private String pendingReason;
    private Instant claimedAt;
    /**
     * True once the owning-module take-down has actually been applied for a claimed HIDE. Persisted before the case is
     * finalized to {@link CaseStatus#HIDDEN}, so a crash between the take-down and the finalize is recoverable (the
     * decision is re-finalized idempotently, never re-applied to the owning module).
     */
    private boolean ownerActionApplied;

    private Instant createdAt;

    @Version
    private Long version;

    protected ModerationCase() {
    }

    public static ModerationCase open(ContentType contentType, String contentRef, String targetId, String reporterId,
                                      FlagSource flagSource, String reason, String reporterNote, Instant createdAt) {
        ModerationCase c = new ModerationCase();
        c.contentType = contentType;
        c.contentRef = contentRef;
        c.targetId = targetId;
        c.reporterId = reporterId;
        c.flagSource = flagSource;
        c.reason = reason;
        c.reporterNote = reporterNote;
        c.status = CaseStatus.PENDING;
        c.createdAt = createdAt;
        return c;
    }

    public void attachAiAssessment(Double aiScore, AiSignals aiSignals) {
        attachAiAssessment(aiScore, null, aiSignals == null ? null : aiSignals.intentLabel(), aiSignals, null);
    }

    public void attachAiAssessment(Double aiScore, String riskLevel, String category, AiSignals aiSignals, String aiPath) {
        this.aiScore = aiScore;
        this.riskLevel = riskLevel;
        this.category = category;
        this.aiSignals = aiSignals;
        this.aiPath = aiPath;
    }

    public void decide(CaseStatus status, String decisionBy, Instant decisionAt, String decisionNote) {
        this.status = status;
        this.decisionBy = decisionBy;
        this.decisionAt = decisionAt;
        this.decisionNote = decisionNote;
    }

    /**
     * Records a durable decision-claim (F3): the case stays PENDING but is marked as being decided by {@code decisionBy}
     * with the given action/note. Persisting this is the version-guarded gate — a concurrent claim loses on save.
     */
    public void claim(ModerationActionType action, String decisionBy, String decisionNote, Instant claimedAt) {
        claim(action, decisionBy, null, decisionNote, claimedAt);
    }

    public void claim(ModerationActionType action, String decisionBy, String pendingReason, String decisionNote,
                      Instant claimedAt) {
        this.pendingAction = action;
        this.pendingReason = pendingReason;
        this.decisionBy = decisionBy;
        this.decisionNote = decisionNote;
        this.claimedAt = claimedAt;
        this.ownerActionApplied = false;
    }

    /** Refreshes {@code claimedAt} to acquire exclusive version-guarded recovery ownership (F3-R2). */
    public void refreshClaimForRecovery(Instant recoveredAt) {
        this.claimedAt = recoveredAt;
    }

    /** Marks that the owning-module take-down for a claimed HIDE has been applied (persist before finalizing). */
    public void markOwnerActionApplied() {
        this.ownerActionApplied = true;
    }

    /** Finalizes a claimed decision to its terminal status and clears the claim. */
    public void finalizeDecision(CaseStatus status, Instant decisionAt) {
        this.status = status;
        this.decisionAt = decisionAt;
        this.pendingAction = null;
        this.pendingReason = null;
        this.claimedAt = null;
    }

    /** Releases a claim without deciding (e.g. the owning-module take-down failed), returning to a clean PENDING case. */
    public void releaseClaim() {
        this.pendingAction = null;
        this.pendingReason = null;
        this.claimedAt = null;
        this.ownerActionApplied = false;
        this.decisionBy = null;
        this.decisionNote = null;
    }

    public String getPendingReason() {
        return pendingReason;
    }

    public String getId() {
        return id;
    }

    public ContentType getContentType() {
        return contentType;
    }

    public String getContentRef() {
        return contentRef;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getReporterId() {
        return reporterId;
    }

    public FlagSource getFlagSource() {
        return flagSource;
    }

    public String getReason() {
        return reason;
    }

    public String getReporterNote() {
        return reporterNote;
    }

    public Double getAiScore() {
        return aiScore;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public String getCategory() {
        return category;
    }

    public AiSignals getAiSignals() {
        return aiSignals;
    }

    public String getAiPath() {
        return aiPath;
    }

    public CaseStatus getStatus() {
        return status;
    }

    public String getDecisionBy() {
        return decisionBy;
    }

    public Instant getDecisionAt() {
        return decisionAt;
    }

    public String getDecisionNote() {
        return decisionNote;
    }

    public ModerationActionType getPendingAction() {
        return pendingAction;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public boolean isOwnerActionApplied() {
        return ownerActionApplied;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Long getVersion() {
        return version;
    }
}
