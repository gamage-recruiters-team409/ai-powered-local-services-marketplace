package com.gamagerecruiters.marketplace.modules.review.controller;

import java.time.Instant;
import java.util.Locale;
import java.util.function.Function;

import org.springframework.http.HttpStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationQueueCounts;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewDetailResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.PublishReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RemoveReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RestoreReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.UndoDecisionRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationQueueFilter;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationQueueQuery;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationQueueTab;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationSource;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService;
import com.gamagerecruiters.marketplace.modules.review.security.ReviewModerationAccess;

import jakarta.validation.Valid;

/** S14–S16 – review moderation for the MODERATOR admin area (FR-REV-003, BR-016), plus restoring a removed review. */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/reviews")
public class ReviewModerationController {

    private final ReviewModerationService moderationService;

    public ReviewModerationController(ReviewModerationService moderationService) {
        this.moderationService = moderationService;
    }

    /**
     * S14 – queue. With {@code tab} (PENDING, REMOVED or RESOLVED): tabs and filters – {@code source} (ALL,
     * RULE_CHECK, AI_SCORE, USER_REPORT), {@code rating} 1–5, submitted {@code from} (inclusive) / {@code to}
     * (exclusive) as ISO-8601 instants, and {@code q} (review text or customer / provider name).
     * Without {@code tab}: the earlier filter ALL (default), FLAGGED or REPORTED; oldest first.
     */
    @GetMapping
    @PreAuthorize(ReviewModerationAccess.AREA_VIEW)
    public ResponseEntity<ModerationPageResponse> getQueue(
            @RequestParam(defaultValue = "ALL") String filter,
            @RequestParam(required = false) String tab,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Integer rating,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (tab == null) {
            return ResponseEntity.ok(moderationService.getQueue(parseFilter(filter), page, size));
        }
        return ResponseEntity.ok(moderationService.getQueue(
                query(tab, source, rating, from, to, q, page, size)));
    }

    /** S14 – number of reviews in each tab for the same filters. */
    @GetMapping("/counts")
    @PreAuthorize(ReviewModerationAccess.AREA_VIEW)
    public ResponseEntity<ModerationQueueCounts> getCounts(
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Integer rating,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(moderationService.getQueueCounts(
                query(ModerationQueueTab.PENDING.name(), source, rating, from, to, q, 0, 1)));
    }

    /** S15 – the review with its open reports and moderation history. */
    @GetMapping("/{reviewId}")
    @PreAuthorize(ReviewModerationAccess.AREA_VIEW)
    public ResponseEntity<ModerationReviewDetailResponse> getDetail(@PathVariable String reviewId) {
        return ResponseEntity.ok(moderationService.getDetail(reviewId));
    }

    /** S16 – publish a held review, or keep a reported review (its reports are closed). */
    @PostMapping("/{reviewId}/publish")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> publish(@PathVariable String reviewId,
                                                            @Valid @RequestBody(required = false) PublishReviewRequest request) {
        return ResponseEntity.ok(moderationService.publish(CurrentUser.getUserId(), reviewId, request));
    }

    /** S16 – remove a review with a reason (shown to the customer). */
    @PostMapping("/{reviewId}/remove")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> remove(@PathVariable String reviewId,
                                                           @Valid @RequestBody RemoveReviewRequest request) {
        return ResponseEntity.ok(moderationService.remove(CurrentUser.getUserId(), reviewId, request));
    }

    /** Restore a removed review (REMOVED -> PUBLISHED). */
    @PostMapping("/{reviewId}/restore")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> restore(@PathVariable String reviewId,
                                                            @Valid @RequestBody RestoreReviewRequest request) {
        return ResponseEntity.ok(moderationService.restore(CurrentUser.getUserId(), reviewId, request));
    }

    /** S15 – approve a provider reply held by the automatic checks (it is shown to customers from now on). */
    @PostMapping("/{reviewId}/reply/approve")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> approveReply(@PathVariable String reviewId,
                                                                 @Valid @RequestBody RestoreReviewRequest request) {
        return ResponseEntity.ok(moderationService.approveReply(CurrentUser.getUserId(), reviewId,
                request.note(), request.revision()));
    }

    /** S15 – hide a provider reply (also one held by the automatic checks); a reason is required. */
    @PostMapping("/{reviewId}/reply/hide")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> hideReply(@PathVariable String reviewId,
                                                              @Valid @RequestBody RemoveReviewRequest request) {
        return ResponseEntity.ok(moderationService.hideReplyFromQueue(CurrentUser.getUserId(), reviewId,
                request.reasonCode(), request.note(), request.revision()));
    }

    /** Undo the moderator's own last decision (toast "Undo"), within a few minutes. */
    @PostMapping("/{reviewId}/undo")
    @PreAuthorize(ReviewModerationAccess.AREA_EDIT)
    public ResponseEntity<ModerationReviewResponse> undo(@PathVariable String reviewId,
                                                         @Valid @RequestBody UndoDecisionRequest request) {
        return ResponseEntity.ok(moderationService.undo(CurrentUser.getUserId(), reviewId, request));
    }

    private static ModerationQueueQuery query(String tab, String source, Integer rating, Instant from, Instant to,
                                              String q, int page, int size) {
        if (rating != null && (rating < 1 || rating > 5)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", "rating must be 1 to 5");
        }
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", "from must be before to");
        }
        if (q != null && q.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", "The search must not exceed 100 characters");
        }
        return new ModerationQueueQuery(
                parse(tab, ModerationQueueTab::valueOf, "tab must be PENDING, REMOVED or RESOLVED"),
                source == null ? null
                        : parse(source, ModerationSource::valueOf, "source must be ALL, RULE_CHECK, AI_SCORE, USER_REPORT or REPLY_CHECK"),
                rating, from, to, q, page, size);
    }

    private static <E> E parse(String value, Function<String, E> valueOf, String message) {
        try {
            return valueOf.apply(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", message);
        }
    }

    private static ModerationQueueFilter parseFilter(String value) {
        try {
            return ModerationQueueFilter.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", "filter must be ALL, FLAGGED or REPORTED");
        }
    }
}
