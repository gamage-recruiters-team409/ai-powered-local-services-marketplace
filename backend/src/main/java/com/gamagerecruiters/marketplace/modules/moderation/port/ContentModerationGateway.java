package com.gamagerecruiters.marketplace.modules.moderation.port;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingModerationRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ModerationDecision;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ContentExcerpt;
import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewDetailResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.RemoveReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService;

/**
 * The single seam between the moderation module and the content-owning modules (WP06 messaging, WP08 reviews,
 * WP03 listings). It only ever calls their <b>public service facades</b> — never their repositories — so each module
 * keeps ownership of its own rules (WP09 boundary, SRS 13.x). Three jobs:
 *
 * <ul>
 *   <li>{@link #fetchExcerpt} — read-only content for the queue / detail and for AI scoring. Best-effort: if the owning
 *       module is unavailable, the content is gone, or the caller lacks rights to read it (e.g. a reporter cannot read
 *       a moderation-only message view), it returns {@link ContentExcerpt#unavailable} rather than failing the flow.</li>
 *   <li>{@link #hide} — apply a HIDE decision through the owning module; throws
 *       {@link ContentModerationUnavailableException} if the type has no wired action or the call fails, so the case is
 *       not marked HIDDEN on a failed take-down.</li>
 *   <li>{@link #onReject} — optional side-effect when a report is dismissed (clears a WP06 message flag).</li>
 * </ul>
 */
@Component
public class ContentModerationGateway {

    private static final Logger log = LoggerFactory.getLogger(ContentModerationGateway.class);

    private final MessageService messageService;
    private final ReviewModerationService reviewModerationService;
    private final ListingService listingService;

    public ContentModerationGateway(MessageService messageService, ReviewModerationService reviewModerationService,
                                    ListingService listingService) {
        this.messageService = messageService;
        this.reviewModerationService = reviewModerationService;
        this.listingService = listingService;
    }

    /**
     * Report-eligibility gate (F1), run <b>before</b> a moderation case is created. Each content type is validated
     * through its owning module's contract so the caller-supplied {@code contentType}/{@code contentRef} cannot open a
     * case against content the reporter may not report, content that does not exist, or a type with no ownership
     * contract. Outcomes are deliberately distinguished:
     *
     * <ul>
     *   <li><b>MESSAGE</b> → {@link MessageService#isMessageParticipant} enforces the WP06 participant rule without any
     *       side effect: a non-participant (or a message the reporter cannot see) gets {@link
     *       org.springframework.security.access.AccessDeniedException} (403). The flag is applied separately via
     *       {@link #flagReportedContent} only after the case is stored (F6-R1).</li>
     *   <li><b>REVIEW / LISTING</b> → public content; existence is confirmed through the owning read facade
     *       ({@code ResourceNotFoundException} → 404 for a nonexistent reference).</li>
     *   <li><b>PROVIDER_PROFILE / COMMENT</b> → no ownership contract wired → {@link
     *       ReportContentTypeUnsupportedException} (422); no case is created.</li>
     * </ul>
     *
     * Authorization failures ({@link org.springframework.security.access.AccessDeniedException}) and {@link ApiException}
     * (404 not-found, 422 unsupported) propagate unchanged; any other owning-module failure is a genuine dependency
     * outage and is surfaced as {@link ContentModerationUnavailableException} (503) rather than a silent case.
     */
    public void validateReportEligibility(ContentType contentType, String contentRef, String reporterId) {
        try {
            switch (contentType) {
                case MESSAGE -> {
                    // Authorize WITHOUT flagging (F6-R1): the flag is applied only after the case is durably stored,
                    // so a persistence failure can never leave a flagged message with no case. A non-participant (or a
                    // message the reporter cannot see) is refused; we do not leak existence to non-participants.
                    if (!messageService.isMessageParticipant(contentRef, reporterId)) {
                        throw new AccessDeniedException(
                                "You can only report messages from your own conversations");
                    }
                }
                case REVIEW -> reviewModerationService.getDetail(contentRef);
                case LISTING -> listingService.getListingById(contentRef);
                case PROVIDER_PROFILE, COMMENT -> throw new ReportContentTypeUnsupportedException(
                        "Reporting is not supported for " + contentType + " content yet");
            }
        } catch (AccessDeniedException | ApiException e) {
            // Authorization (403), not-found (404) and unsupported-type (422) are meaningful reporter-facing outcomes.
            throw e;
        } catch (RuntimeException ex) {
            log.warn("event=MODERATION_REPORT_ELIGIBILITY_FAILED contentType={} cause={} msg={}", contentType,
                    ex.getClass().getSimpleName(), ex.getMessage());
            throw new ContentModerationUnavailableException(
                    "Could not verify this " + contentType + " report right now. Please try again later.");
        }
    }

    /**
     * Flags the owning content as user-reported, called by WP09 <b>after</b> the moderation case is durably persisted
     * (F6-R1). Keeping the flag strictly after case creation means (a) a case always exists before its flag, so a
     * concurrent reject's count-then-clear stays consistent, and (b) an insert failure can never orphan a flag.
     * Only MESSAGE carries a WP06 flag; other content types have no equivalent and this is a no-op.
     */
    public void flagReportedContent(ContentType contentType, String contentRef) {
        if (contentType == ContentType.MESSAGE) {
            messageService.flagMessage(contentRef, FlagSource.USER_REPORT);
        }
    }

    /**
     * Lists flagged WP06 messages for the MODERATOR reported-content queue (message items). Reads the WP06 public
     * facade only. That facade requires MODERATOR/SUPER_ADMIN, so this is called only from the MODERATOR moderation
     * area — never from the ADMIN area (it would 403). {@code flagSource} and {@code status} are optional filters
     * (null = all); results are newest-flag-first.
     */
    public ModerationMessagePageResponse listFlaggedMessages(FlagSource flagSource, MessageStatus status,
                                                             int page, int size) {
        return messageService.listFlaggedMessages(flagSource, status, page, size);
    }

    /**
     * Count-only flagged-message total for the moderation dashboard (MODERATOR area), obtained via a minimal
     * single-row page. Same MODERATOR/SUPER_ADMIN authorization constraint as {@link #listFlaggedMessages}.
     */
    public long countFlaggedMessages() {
        return messageService.listFlaggedMessages(null, null, 0, 1).totalElements();
    }

    /** Read-only excerpt for display and scoring. Never throws; returns {@code unavailable} on any failure. */
    public ContentExcerpt fetchExcerpt(ContentType contentType, String contentRef) {
        return fetchExcerptInternal(contentType, contentRef, false);
    }

    /**
     * Read-only excerpt fetched during report creation (reporter context). For MESSAGE, uses the participant-authorized
     * WP06 facade instead of the moderator-only view. Never throws; returns {@code unavailable} on any failure.
     */
    public ContentExcerpt fetchExcerptForReport(ContentType contentType, String contentRef) {
        return fetchExcerptInternal(contentType, contentRef, true);
    }

    private ContentExcerpt fetchExcerptInternal(ContentType contentType, String contentRef, boolean forReport) {
        try {
            return switch (contentType) {
                case MESSAGE -> {
                    ModerationMessageResponse m = forReport
                            ? messageService.getMessageForReport(contentRef)
                            : messageService.getMessageForModeration(contentRef);
                    if (m == null) {
                        yield ContentExcerpt.unavailable(contentType.name());
                    }
                    yield new ContentExcerpt(true, contentType.name(), m.body(), m.senderId(),
                            m.status() == null ? null : m.status().name());
                }
                case REVIEW -> {
                    ModerationReviewDetailResponse d = reviewModerationService.getDetail(contentRef);
                    ModerationReviewResponse r = d.review();
                    yield new ContentExcerpt(true, contentType.name(), r.comment(), r.customerId(),
                            r.status() == null ? null : r.status().name());
                }
                case LISTING -> {
                    ListingResponse l = listingService.getListingForModeration(contentRef);
                    String text = l.title() == null ? "" : l.title();
                    if (l.description() != null && !l.description().isBlank()) {
                        text = text.isBlank() ? l.description() : text + "\n\n" + l.description();
                    }
                    yield new ContentExcerpt(true, contentType.name(), text, l.providerId(),
                            l.status() == null ? null : l.status().name());
                }
                case PROVIDER_PROFILE, COMMENT -> ContentExcerpt.unavailable(contentType.name());
            };
        } catch (RuntimeException ex) {
            log.info("event=MODERATION_EXCERPT_UNAVAILABLE contentType={} cause={}", contentType,
                    ex.getClass().getSimpleName());
            return ContentExcerpt.unavailable(contentType.name());
        }
    }

    /**
     * Applies a take-down via the owning module. The moderator's id and note are passed through. On unsupported type or
     * any owning-module failure, throws {@link ContentModerationUnavailableException} so the case stays un-hidden.
     */
    public void hide(ContentType contentType, String contentRef, String moderatorId, String reason, String note) {
        String effectiveReason = reason != null && !reason.isBlank() ? reason : note;
        try {
            switch (contentType) {
                case MESSAGE -> messageService.hideMessage(contentRef, moderatorId, effectiveReason);
                case REVIEW -> {
                    // WP08 remove is a conditional update on the review's current moderationRevision, which we read now.
                    ModerationReviewDetailResponse detail = reviewModerationService.getDetail(contentRef);
                    long revision = detail.review().moderationRevision();
                    reviewModerationService.remove(moderatorId, contentRef,
                            new RemoveReviewRequest(RemovalReason.OTHER, note, revision));
                }
                case LISTING -> listingService.moderateListing(moderatorId, contentRef,
                        new ListingModerationRequest(ModerationDecision.REJECT, effectiveReason));
                case PROVIDER_PROFILE, COMMENT -> throw new ContentModerationUnavailableException(
                        "No take-down action is wired for " + contentType + " content yet");
            }
        } catch (ContentModerationUnavailableException e) {
            throw e;
        } catch (RuntimeException ex) {
            log.warn("event=MODERATION_HIDE_DELEGATION_FAILED contentType={} cause={} msg={}", contentType,
                    ex.getClass().getSimpleName(), ex.getMessage());
            throw new ContentModerationUnavailableException(
                    "The owning module could not take down this " + contentType + " content: " + ex.getMessage());
        }
    }

    /** Optional side-effect when a report is dismissed. Best-effort — a failure here never fails the decision. */
    public void onReject(ContentType contentType, String contentRef) {
        if (contentType != ContentType.MESSAGE) {
            return;
        }
        try {
            messageService.clearFlag(contentRef);
        } catch (RuntimeException ex) {
            log.info("event=MODERATION_CLEAR_FLAG_SKIPPED contentRef={} cause={}", contentRef,
                    ex.getClass().getSimpleName());
        }
    }
}
