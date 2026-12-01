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
    private AiSignals aiSignals;

    private CaseStatus status;
    private String decisionBy;
    private Instant decisionAt;
    private String decisionNote;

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
        this.aiScore = aiScore;
        this.aiSignals = aiSignals;
    }

    public void decide(CaseStatus status, String decisionBy, Instant decisionAt, String decisionNote) {
        this.status = status;
        this.decisionBy = decisionBy;
        this.decisionAt = decisionAt;
        this.decisionNote = decisionNote;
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

    public AiSignals getAiSignals() {
        return aiSignals;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Long getVersion() {
        return version;
    }
}
