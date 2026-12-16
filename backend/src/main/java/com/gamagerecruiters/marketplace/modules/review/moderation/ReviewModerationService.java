package com.gamagerecruiters.marketplace.modules.review.moderation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationAction;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.domain.ReportStatus;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewReport;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationPageResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationQueueCounts;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReplyResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewDetailResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.PublishReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RemoveReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.RestoreReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.ReportReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewReportResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.UndoDecisionRequest;
import com.gamagerecruiters.marketplace.modules.review.mapper.ReviewMapper;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewAtomicUpdates;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewNotifier;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewPeople;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingStatsService;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewTransactions;

/**
 * Review reports and moderation decisions (FR-REV-003, S10 and S14–S16).
 *
 * <ul>
 *   <li>Report: a signed-in user (not the review's author) reports a PUBLISHED review once. The report and the
 *       review's open-report counter are written in one transaction. The review stays visible (a report alone
 *       does not change the status); it appears in the moderation queue.</li>
 *   <li>Queue: reviews held by the automated checks (AWAITING_MODERATION) and published reviews with open
 *       reports, oldest first.</li>
 *   <li>Decision: publish a held review, keep a reported review (reports dismissed), or remove a review with a
 *       reason. The moderator sends the review's {@code moderationRevision} they saw; each decision is one
 *       conditional update on that revision (two decisions based on the same state cannot both succeed, also when
 *       the status does not change, e.g. dismissing reports), is recorded in the
 *       review's moderation history (BR-014), closes the open reports in the same transaction, and recalculates
 *       the stored ratings (FR-REV-004). Providers can never delete reviews (BR-012).</li>
 *   <li>Restore: a moderator can put a removed review back (REMOVED -> PUBLISHED), with the same revision rule.</li>
 *   <li>Undo: a moderator can undo their own last decision for {@link #UNDO_WINDOW} (toast "Undo"): the review
 *       goes back to its earlier status and removal reason, and the reports that decision closed are opened again,
 *       in one transaction with the same revision rule.</li>
 *   <li>Queue tabs and filters (S14): Pending / Removed / Resolved, source, star rating, submitted date and a
 *       search on the review text and the customer / provider name; counts per tab for the same filters.</li>
 *   <li>Provider replies: a moderator can hide a provider's reply and show it again (same revision rule). The
 *       review, its status and the ratings do not change; the decision is recorded in the review's history.</li>
 *   <li>Other modules (WP09 Admin Console) use the same rules through {@link ReviewModerationFacade}.</li>
 * </ul>
 */
@Service
public class ReviewModerationService implements ReviewModerationFacade {

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 50;

    /** How long a moderator can undo their own last decision. */
    public static final Duration UNDO_WINDOW = Duration.ofMinutes(10);

    private static final Set<ModerationAction> UNDOABLE = EnumSet.of(ModerationAction.PUBLISHED,
            ModerationAction.REPORTS_DISMISSED, ModerationAction.REMOVED, ModerationAction.RESTORED);

    /**
     * Decisions after which a published review counts as resolved (S14 "Resolved" tab): review decisions and,
     * since provider replies are moderated too, reply decisions (TL F3).
     */
    private static final List<String> RESOLVING_ACTIONS = List.of(ModerationAction.PUBLISHED.name(),
            ModerationAction.REPORTS_DISMISSED.name(), ModerationAction.RESTORED.name(),
            ModerationAction.REPLY_APPROVED.name(), ModerationAction.REPLY_HIDDEN.name(),
            ModerationAction.REPLY_RESTORED.name());

    private static final List<String> RULE_FLAGS = List.of(ModerationFlag.CONTACT_DETAILS.name(),
            ModerationFlag.LINK.name(), ModerationFlag.BLOCKED_WORDS.name());

    private static final Pattern SPECIAL_REGEX_CHARS = Pattern.compile("[\\\\^$.|?*+()\\[\\]{}]");

    /** At most this many customers / providers are looked up for a name search. */
    static final int MAX_NAME_LOOKUP = 500;

    private static final Logger log = LoggerFactory.getLogger(ReviewModerationService.class);

    private final ReviewRepository reviewRepository;
    private final MongoTemplate mongoTemplate;
    private final ReviewAtomicUpdates reviewUpdates;
    private final ReviewTransactions transactions;
    private final ReviewRatingStatsService ratingStats;
    private final ReviewPeople people;
    private final ReviewNotifier notifier;
    private final Clock clock;

    @Autowired
    public ReviewModerationService(ReviewRepository reviewRepository, MongoTemplate mongoTemplate,
                                   ReviewAtomicUpdates reviewUpdates, ReviewTransactions transactions,
                                   ReviewRatingStatsService ratingStats, ReviewPeople people,
                                   ReviewNotifier notifier) {
        this(reviewRepository, mongoTemplate, reviewUpdates, transactions, ratingStats, people, notifier,
                Clock.systemUTC());
    }

    ReviewModerationService(ReviewRepository reviewRepository, MongoTemplate mongoTemplate,
                            ReviewAtomicUpdates reviewUpdates, ReviewTransactions transactions,
                            ReviewRatingStatsService ratingStats, ReviewPeople people, ReviewNotifier notifier,
                            Clock clock) {
        this.reviewRepository = reviewRepository;
        this.mongoTemplate = mongoTemplate;
        this.reviewUpdates = reviewUpdates;
        this.transactions = transactions;
        this.ratingStats = ratingStats;
        this.people = people;
        this.notifier = notifier;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ S10 report

    public ReviewReportResponse reportReview(String reporterId, Role reporterRole, String reviewId,
                                             ReportReviewRequest request) {
        Review review = findReview(reviewId);
        if (reporterId != null && reporterId.equals(review.getCustomerId())) {
            throw new ResourceConflictException("REVIEW_REPORT_NOT_ALLOWED", "You cannot report your own review");
        }
        if (review.getStatus() != ReviewStatus.PUBLISHED) {
            throw notPublished();
        }

        Instant now = clock.instant();
        ReviewReport report = new ReviewReport();
        report.setReviewId(reviewId);
        report.setReporterId(reporterId);
        report.setReporterRole(reporterRole);
        report.setReason(request.reason());
        report.setDetails(trimToNull(request.details()));
        report.setStatus(ReportStatus.OPEN);
        report.setCreatedAt(now);

        ReviewReport saved = transactions.inTransaction(() -> {
            ReviewReport inserted;
            try {
                inserted = mongoTemplate.insert(report);
            } catch (DuplicateKeyException ex) {
                // Unique index reviewId + reporterId: one report per user per review
                throw new ResourceConflictException("REVIEW_ALREADY_REPORTED", "You have already reported this review");
            }
            // Counted only while the review is still published; otherwise the whole report is rolled back
            reviewUpdates.addOpenReport(reviewId, now).orElseThrow(ReviewModerationService::notPublished);
            return inserted;
        });
        log.info("event=REVIEW_REPORTED reviewId={} reportId={} reason={} reporterRole={}",
                reviewId, saved.getId(), saved.getReason(), reporterRole);
        return ReviewMapper.toReportResponse(saved);
    }

    // ------------------------------------------------------------------ S14 queue, S15 detail

    public ModerationPageResponse getQueue(ModerationQueueFilter filter, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        Query query = new Query(queueCriteria(filter == null ? ModerationQueueFilter.ALL : filter));
        long total = mongoTemplate.count(query, Review.class);
        query.with(Sort.by(Sort.Direction.ASC, "createdAt")).skip((long) safePage * safeSize).limit(safeSize);
        List<Review> reviews = mongoTemplate.find(query, Review.class);

        List<ModerationReviewResponse> content = toModerationResponses(reviews);
        int totalPages = (int) Math.ceil((double) total / safeSize);
        return new ModerationPageResponse(content, safePage, safeSize, total, totalPages);
    }

    /**
     * S14 queue with tabs and filters. Pending: oldest first (as before); Removed / Resolved: latest change first.
     */
    public ModerationPageResponse getQueue(ModerationQueueQuery request) {
        int safePage = Math.max(request.page(), 0);
        int safeSize = Math.min(Math.max(request.size(), 1), MAX_PAGE_SIZE);
        Set<String> nameMatches = nameMatches(request);

        Query query = new Query(queueCriteria(request, nameMatches));
        long total = mongoTemplate.count(query, Review.class);
        Sort sort = request.tab() == ModerationQueueTab.PENDING
                ? Sort.by(Sort.Direction.ASC, "createdAt").and(Sort.by("_id"))
                : Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by("_id"));
        query.with(sort).skip((long) safePage * safeSize).limit(safeSize);
        List<Review> reviews = mongoTemplate.find(query, Review.class);

        int totalPages = (int) Math.ceil((double) total / safeSize);
        return new ModerationPageResponse(toModerationResponses(reviews), safePage, safeSize, total, totalPages);
    }

    /** S14 tab counts for the same filters. */
    public ModerationQueueCounts getQueueCounts(ModerationQueueQuery request) {
        Set<String> nameMatches = nameMatches(request);
        return new ModerationQueueCounts(
                count(request.withTab(ModerationQueueTab.PENDING), nameMatches),
                count(request.withTab(ModerationQueueTab.REMOVED), nameMatches),
                count(request.withTab(ModerationQueueTab.RESOLVED), nameMatches));
    }

    /**
     * Customers / providers of the reviews in scope (all tabs, same filters except the search) whose name contains
     * the search text. Names are read in one call for at most {@link #MAX_NAME_LOOKUP} people.
     */
    private Set<String> nameMatches(ModerationQueueQuery request) {
        if (request.search() == null) {
            return Set.of();
        }
        Query scope = new Query(criteria(null, request, null, false));
        Set<String> ids = new java.util.LinkedHashSet<>();
        ids.addAll(mongoTemplate.findDistinct(scope, "providerId", Review.class, String.class));
        ids.addAll(mongoTemplate.findDistinct(scope, "customerId", Review.class, String.class));
        return people.idsWithNameContaining(ids.stream().filter(Objects::nonNull).limit(MAX_NAME_LOOKUP).toList(),
                request.search());
    }

    private long count(ModerationQueueQuery request, Set<String> nameMatches) {
        return mongoTemplate.count(new Query(queueCriteria(request, nameMatches)), Review.class);
    }

    public ModerationReviewDetailResponse getDetail(String reviewId) {
        Review review = findReview(reviewId);
        List<ReviewReportResponse> openReports = openReports(reviewId).stream()
                .map(ReviewMapper::toReportResponse)
                .toList();
        List<ModerationEntry> history = review.getModerationHistory() == null ? List.of() : review.getModerationHistory();
        return new ModerationReviewDetailResponse(
                toModerationResponses(List.of(review)).get(0),
                openReports,
                history.stream().map(ReviewMapper::toEntryResponse).toList());
    }

    // ------------------------------------------------------------------ S16 decisions

    /** Publishes a held review, or keeps a reported published review and closes its reports. */
    public ModerationReviewResponse publish(String moderatorId, String reviewId, PublishReviewRequest request) {
        long revision = requireRevision(request == null ? null : request.revision());
        // A reason is required (S16), also for Java callers that skip Bean Validation
        if (request.reasonCode() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please choose a reason");
        }
        Review review = findReview(reviewId);
        ReviewStatus status = review.getStatus();
        ModerationAction action;
        boolean requireReports;
        if (status == ReviewStatus.AWAITING_MODERATION) {
            action = ModerationAction.PUBLISHED;
            requireReports = false;
        } else if (status == ReviewStatus.PUBLISHED && review.getOpenReportCount() > 0) {
            action = ModerationAction.REPORTS_DISMISSED;
            requireReports = true;
        } else if (status == ReviewStatus.REMOVED) {
            throw alreadyRemoved();
        } else {
            throw new ResourceConflictException("REVIEW_NOT_IN_MODERATION",
                    "This review is not waiting for a moderation decision");
        }

        Instant now = clock.instant();
        ModerationEntry entry = ModerationEntry.of(action, status, ReviewStatus.PUBLISHED, moderatorId, now);
        entry.setPublishReason(request.reasonCode());
        entry.setNote(trimToNull(request.note()));

        Review decided = decide(review, revision, requireReports, ReviewStatus.PUBLISHED, null, entry, action,
                moderatorId, now);
        if (action == ModerationAction.PUBLISHED) {
            // A held review became visible; keeping a reported review changes nothing for author or provider
            notifier.published(decided);
        }
        return toModerationResponses(List.of(decided)).get(0);
    }

    /** Removes a held or published review with a reason that is shown to the customer. */
    public ModerationReviewResponse remove(String moderatorId, String reviewId, RemoveReviewRequest request) {
        long revision = requireRevision(request.revision());
        Review review = findReview(reviewId);
        ReviewStatus status = review.getStatus();
        if (status == ReviewStatus.REMOVED) {
            throw alreadyRemoved();
        }

        Instant now = clock.instant();
        ModerationEntry entry = ModerationEntry.of(ModerationAction.REMOVED, status, ReviewStatus.REMOVED, moderatorId, now);
        entry.setReasonCode(request.reasonCode());
        entry.setNote(trimToNull(request.note()));

        Review decided = decide(review, revision, false, ReviewStatus.REMOVED, request.reasonCode(), entry,
                ModerationAction.REMOVED, moderatorId, now);
        notifier.removed(decided);
        return toModerationResponses(List.of(decided)).get(0);
    }

    /** Restores a removed review (REMOVED -> PUBLISHED); the removal reason is cleared. */
    public ModerationReviewResponse restore(String moderatorId, String reviewId, RestoreReviewRequest request) {
        long revision = requireRevision(request == null ? null : request.revision());
        Review review = findReview(reviewId);
        if (review.getStatus() != ReviewStatus.REMOVED) {
            throw new ResourceConflictException("REVIEW_NOT_REMOVED", "Only a removed review can be restored");
        }

        Instant now = clock.instant();
        ModerationEntry entry = ModerationEntry.of(ModerationAction.RESTORED, ReviewStatus.REMOVED,
                ReviewStatus.PUBLISHED, moderatorId, now);
        entry.setNote(trimToNull(request.note()));

        Review decided = decide(review, revision, false, ReviewStatus.PUBLISHED, null, entry,
                ModerationAction.RESTORED, moderatorId, now);
        notifier.restored(decided);
        return toModerationResponses(List.of(decided)).get(0);
    }

    /**
     * Undoes the moderator's own last decision (publish, keep, remove or restore) within {@link #UNDO_WINDOW}:
     * the review goes back to the status it had before, with the removal reason that applies to it, and the reports
     * that decision closed are opened again. One transaction; the review must still have the revision that the
     * decision produced, so an undo after any later change is rejected (409).
     */
    public ModerationReviewResponse undo(String moderatorId, String reviewId, UndoDecisionRequest request) {
        long revision = requireRevision(request == null ? null : request.revision());
        Review review = findReview(reviewId);
        List<ModerationEntry> history = review.getModerationHistory() == null ? List.of() : review.getModerationHistory();
        ModerationEntry last = history.isEmpty() ? null : history.get(history.size() - 1);
        Instant now = clock.instant();
        if (last == null || !UNDOABLE.contains(last.getAction()) || !Objects.equals(moderatorId, last.getActorId())
                || last.getAt() == null || now.isAfter(last.getAt().plus(UNDO_WINDOW))
                || review.getStatus() != last.getToStatus() || last.getFromStatus() == null) {
            throw new ResourceConflictException("REVIEW_UNDO_NOT_AVAILABLE",
                    "This decision can no longer be undone");
        }
        if (review.getModerationRevision() != revision) {
            throw staleRevision();
        }

        ReviewStatus currentStatus = review.getStatus();
        ReviewStatus target = last.getFromStatus();
        RemovalReason removalReason = target == ReviewStatus.REMOVED ? previousRemovalReason(history) : null;
        ModerationEntry entry = ModerationEntry.of(ModerationAction.UNDONE, currentStatus, target, moderatorId, now);
        entry.setUndoneAction(last.getAction());

        Review undone = transactions.inTransaction(() -> {
            int reopened = reopenReports(reviewId, last);
            return reviewUpdates.applyUndo(reviewId, revision, currentStatus, target, removalReason, reopened, entry, now)
                    .orElseThrow(ReviewModerationService::staleRevision);
        });
        log.info("event=REVIEW_DECISION_UNDONE reviewId={} undone={} from={} to={} moderatorId={}",
                reviewId, last.getAction(), currentStatus, target, moderatorId);
        ratingStats.recompute(undone.getProviderId(), undone.getListingId());
        if (last.getAction() == ModerationAction.REMOVED && target == ReviewStatus.PUBLISHED) {
            notifier.restored(undone);
        } else if (last.getAction() == ModerationAction.RESTORED) {
            notifier.removed(undone);
        }
        return toModerationResponses(List.of(undone)).get(0);
    }

    /** The reason of the latest removal in the history (for undoing a restore). */
    private static RemovalReason previousRemovalReason(List<ModerationEntry> history) {
        for (int i = history.size() - 1; i >= 0; i--) {
            ModerationEntry entry = history.get(i);
            if (entry.getAction() == ModerationAction.REMOVED && entry.getReasonCode() != null) {
                return entry.getReasonCode();
            }
        }
        return RemovalReason.OTHER;
    }

    /** Opens again the reports that the undone decision closed; returns how many. */
    private int reopenReports(String reviewId, ModerationEntry decision) {
        Query query = new Query(Criteria.where("reviewId").is(reviewId)
                .and("status").is(ReportStatus.RESOLVED.name())
                .and("resolution").is(decision.getAction().name())
                .and("resolvedBy").is(decision.getActorId())
                .and("resolvedAt").is(decision.getAt()));
        Update update = new Update()
                .set("status", ReportStatus.OPEN)
                .unset("resolution")
                .unset("resolvedBy")
                .unset("resolvedAt");
        return (int) mongoTemplate.updateMulti(query, update, ReviewReport.class).getModifiedCount();
    }

    // ------------------------------------------------------------------ ReviewModerationFacade (WP09)

    @Override
    public ModerationReviewDetailResponse getReviewForModeration(String reviewId) {
        return getDetail(reviewId);
    }

    @Override
    public ModerationReviewResponse hideReview(String moderatorId, String reviewId, RemovalReason reasonCode,
                                               String note, Long revision) {
        // Same validation as the REST request (RemoveReviewRequest), because a Java call skips Bean Validation
        if (reasonCode == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please choose a reason");
        }
        return remove(moderatorId, reviewId, new RemoveReviewRequest(reasonCode, requireNoteLength(note), revision));
    }

    @Override
    public ModerationReviewResponse restoreReview(String moderatorId, String reviewId, String note, Long revision) {
        return restore(moderatorId, reviewId, new RestoreReviewRequest(requireNoteLength(note), revision));
    }

    @Override
    public ModerationReplyResponse getReplyForModeration(String reviewId) {
        Review review = findReview(reviewId);
        requireReply(review);
        return toReplyModerationResponse(review);
    }

    @Override
    public ModerationReplyResponse hideReply(String moderatorId, String reviewId, RemovalReason reasonCode,
                                             String note, Long revision) {
        if (reasonCode == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please choose a reason");
        }
        return decideReply(moderatorId, reviewId, true, reasonCode, requireNoteLength(note), revision);
    }

    @Override
    public ModerationReplyResponse restoreReply(String moderatorId, String reviewId, String note, Long revision) {
        return decideReply(moderatorId, reviewId, false, null, requireNoteLength(note), revision);
    }

    private ModerationReplyResponse decideReply(String moderatorId, String reviewId, boolean hide,
                                                RemovalReason reasonCode, String note, Long revision) {
        long expectedRevision = requireRevision(revision);
        Review review = findReview(reviewId);
        ProviderReply reply = requireReply(review);
        if (hide && reply.isHidden()) {
            throw new ResourceConflictException("REPLY_ALREADY_HIDDEN", "This reply has already been hidden");
        }
        if (!hide && !reply.isHidden()) {
            throw new ResourceConflictException("REPLY_NOT_HIDDEN", "Only a hidden reply can be restored");
        }
        if (review.getModerationRevision() != expectedRevision) {
            throw staleRevision();
        }

        Instant now = clock.instant();
        ModerationAction action = hide ? ModerationAction.REPLY_HIDDEN : ModerationAction.REPLY_RESTORED;
        // The review's status does not change: from and to are the current status
        ModerationEntry entry = ModerationEntry.of(action, review.getStatus(), review.getStatus(), moderatorId, now);
        entry.setReasonCode(reasonCode);
        entry.setNote(trimToNull(note));

        Review decided = reviewUpdates.applyReplyModeration(reviewId, expectedRevision, hide, reasonCode, moderatorId,
                        entry, now)
                .orElseThrow(ReviewModerationService::staleRevision);
        log.info("event=REVIEW_REPLY_MODERATED reviewId={} action={} moderatorId={}", reviewId, action, moderatorId);
        return toReplyModerationResponse(decided);
    }

    /**
     * Approves a provider reply held by the automatic checks (S15): it is shown to customers from now on and the
     * customer is told about the reply. Needs the revision the moderator saw (409 when it changed meanwhile).
     */
    public ModerationReviewResponse approveReply(String moderatorId, String reviewId, String note, Long revision) {
        long expectedRevision = requireRevision(revision);
        Review review = findReview(reviewId);
        ProviderReply reply = requireReply(review);
        if (!reply.isAwaitingModeration() || reply.isHidden()) {
            throw new ResourceConflictException("REPLY_NOT_AWAITING_MODERATION",
                    "This reply is not waiting for a moderator");
        }
        if (review.getModerationRevision() != expectedRevision) {
            throw staleRevision();
        }
        Instant now = clock.instant();
        ModerationEntry entry = ModerationEntry.of(ModerationAction.REPLY_APPROVED, review.getStatus(),
                review.getStatus(), moderatorId, now);
        entry.setNote(trimToNull(requireNoteLength(note)));
        Review approved = reviewUpdates.applyReplyApproval(reviewId, expectedRevision, entry, now)
                .orElseThrow(ReviewModerationService::staleRevision);
        log.info("event=REVIEW_REPLY_APPROVED reviewId={} moderatorId={}", reviewId, moderatorId);
        // Notified only if the customer has never been told about this reply (e.g. not after public -> held -> approved)
        reviewUpdates.claimReplyNotification(reviewId, now).ifPresent(notifier::replyPosted);
        return toModerationResponses(List.of(approved)).get(0);
    }

    /** Hides a provider reply (also one waiting for a moderator) – the same rules as {@link #hideReply}. */
    public ModerationReviewResponse hideReplyFromQueue(String moderatorId, String reviewId, RemovalReason reasonCode,
                                                       String note, Long revision) {
        hideReply(moderatorId, reviewId, reasonCode, note, revision);
        return toModerationResponses(List.of(findReview(reviewId))).get(0);
    }

    private static ProviderReply requireReply(Review review) {
        ProviderReply reply = review.getProviderReply();
        if (reply == null) {
            throw new ResourceNotFoundException("REPLY_NOT_FOUND", "This review has no provider reply");
        }
        return reply;
    }

    private ModerationReplyResponse toReplyModerationResponse(Review review) {
        Map<String, String> names = people.namesOf(Arrays.asList(review.getProviderId(), review.getCustomerId()));
        ProviderReply reply = review.getProviderReply();
        return new ModerationReplyResponse(
                review.getId(),
                review.getProviderId(),
                names.get(review.getProviderId()),
                review.getCustomerId(),
                names.get(review.getCustomerId()),
                review.getStatus(),
                review.getComment(),
                reply.getText(),
                reply.getRepliedAt(),
                reply.isHidden(),
                reply.getHiddenAt(),
                reply.getHiddenBy(),
                reply.getHiddenReason(),
                review.getModerationRevision());
    }

    private static String requireNoteLength(String note) {
        if (note != null && note.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The note must not exceed 500 characters");
        }
        return note;
    }

    private Review decide(Review review, long revision, boolean requireReports, ReviewStatus newStatus,
                          RemovalReason removalReason,
                          ModerationEntry entry, ModerationAction resolution, String moderatorId, Instant now) {
        String reviewId = review.getId();
        ReviewStatus expectedStatus = review.getStatus();
        if (review.getModerationRevision() != revision) {
            // Already outdated before trying: the moderator decided on a state that has changed since
            throw staleRevision();
        }
        Review decided = transactions.inTransaction(() -> {
            // Same check inside the conditional update, so a decision committed meanwhile also makes this one fail
            Review updated = reviewUpdates.applyModerationDecision(reviewId, revision, expectedStatus, requireReports,
                            newStatus, removalReason, entry, now)
                    .orElseThrow(ReviewModerationService::staleRevision);
            resolveOpenReports(reviewId, resolution, moderatorId, now);
            return updated;
        });
        log.info("event=REVIEW_MODERATED reviewId={} action={} from={} to={} moderatorId={}",
                reviewId, resolution, expectedStatus, newStatus, moderatorId);
        ratingStats.recompute(decided.getProviderId(), decided.getListingId());
        return decided;
    }

    // ------------------------------------------------------------------ helpers

    /** Reviews in the moderation queue for the filter; also used for the Admin Console "Reported Content" count. */
    public static Criteria queueCriteria(ModerationQueueFilter filter) {
        Criteria flagged = Criteria.where("status").is(ReviewStatus.AWAITING_MODERATION.name());
        Criteria reported = Criteria.where("status").is(ReviewStatus.PUBLISHED.name()).and("openReportCount").gt(0);
        return switch (filter) {
            case FLAGGED -> flagged;
            case REPORTED -> reported;
            case ALL -> new Criteria().orOperator(flagged, reported);
        };
    }

    /**
     * A provider reply waiting for a moderator. It only counts while the review is PUBLISHED: a removed review is
     * in the Removed tab only, even if its reply was still waiting (if the review is restored, the reply waits again).
     */
    static Criteria replyPending() {
        return Criteria.where("status").is(ReviewStatus.PUBLISHED.name()).and("providerReply.awaitingModeration").is(true);
    }

    /** S14: tab + filters (all conditions must hold). {@code nameMatches}: users whose name matched the search. */
    static Criteria queueCriteria(ModerationQueueQuery request, Collection<String> nameMatches) {
        return criteria(request.tab(), request, nameMatches, true);
    }

    /** tab null = any tab; withSearch false = ignore the search (used to find the people to look up). */
    private static Criteria criteria(ModerationQueueTab tab, ModerationQueueQuery request,
                                     Collection<String> nameMatches, boolean withSearch) {
        List<Criteria> parts = new ArrayList<>();
        if (tab != null) {
            // Mutually exclusive (TL F3): REMOVED by status; PENDING = waiting for a moderator; RESOLVED = published,
            // nothing waiting, and decided at least once. A reply only waits while its review is PUBLISHED.
            parts.add(switch (tab) {
                case PENDING -> new Criteria().orOperator(queueCriteria(ModerationQueueFilter.ALL), replyPending());
                case REMOVED -> Criteria.where("status").is(ReviewStatus.REMOVED.name());
                case RESOLVED -> new Criteria().andOperator(
                        Criteria.where("status").is(ReviewStatus.PUBLISHED.name()),
                        Criteria.where("openReportCount").not().gt(0),
                        Criteria.where("providerReply.awaitingModeration").ne(true),
                        Criteria.where("moderationHistory.action").in(RESOLVING_ACTIONS));
            });
        }
        // The same rules as ReviewMapper.moderationSource: a reply waiting on a published review comes first
        Criteria replyNotPending = new Criteria().norOperator(replyPending());
        switch (request.source()) {
            case REPLY_CHECK -> parts.add(replyPending());
            case RULE_CHECK -> parts.add(new Criteria().andOperator(replyNotPending,
                    Criteria.where("moderationFlags").in(RULE_FLAGS)));
            case AI_SCORE -> parts.add(new Criteria().andOperator(replyNotPending,
                    Criteria.where("moderationFlags").all(List.of(ModerationFlag.AI_SCORE.name())).nin(RULE_FLAGS)));
            case USER_REPORT -> parts.add(new Criteria().andOperator(replyNotPending, new Criteria().orOperator(
                    Criteria.where("moderationFlags").is(null),
                    Criteria.where("moderationFlags").size(0))));
            case ALL -> {
                // any source
            }
        }
        if (request.rating() != null) {
            parts.add(Criteria.where("rating").is(request.rating()));
        }
        if (request.from() != null || request.to() != null) {
            Criteria created = Criteria.where("createdAt");
            if (request.from() != null) {
                created = created.gte(request.from());
            }
            if (request.to() != null) {
                created = created.lt(request.to());
            }
            parts.add(created);
        }
        if (withSearch && request.search() != null) {
            List<Criteria> matches = new ArrayList<>();
            matches.add(Criteria.where("comment").regex(escapeRegex(request.search()), "i"));
            if (nameMatches != null && !nameMatches.isEmpty()) {
                matches.add(Criteria.where("providerId").in(nameMatches));
                matches.add(Criteria.where("customerId").in(nameMatches));
            }
            parts.add(new Criteria().orOperator(matches));
        }
        return parts.isEmpty() ? new Criteria() : new Criteria().andOperator(parts);
    }

    /** The search text as a literal regular expression (every special character escaped). */
    static String escapeRegex(String text) {
        return SPECIAL_REGEX_CHARS.matcher(text).replaceAll("\\\\$0");
    }

    private List<ReviewReport> openReports(String reviewId) {
        Query query = new Query(Criteria.where("reviewId").is(reviewId).and("status").is(ReportStatus.OPEN.name()))
                .with(Sort.by(Sort.Direction.ASC, "createdAt"));
        return mongoTemplate.find(query, ReviewReport.class);
    }

    private void resolveOpenReports(String reviewId, ModerationAction resolution, String moderatorId, Instant now) {
        Query query = new Query(Criteria.where("reviewId").is(reviewId).and("status").is(ReportStatus.OPEN.name()));
        Update update = new Update()
                .set("status", ReportStatus.RESOLVED)
                .set("resolution", resolution)
                .set("resolvedBy", moderatorId)
                .set("resolvedAt", now);
        mongoTemplate.updateMulti(query, update, ReviewReport.class);
    }

    private List<ModerationReviewResponse> toModerationResponses(List<Review> reviews) {
        List<String> ids = new ArrayList<>();
        reviews.forEach(r -> {
            ids.add(r.getCustomerId());
            ids.add(r.getProviderId());
        });
        Map<String, String> names = people.namesOf(ids);
        return reviews.stream()
                .map(r -> ReviewMapper.toModerationResponse(r, names.get(r.getProviderId()), names.get(r.getCustomerId())))
                .toList();
    }

    private Review findReview(String reviewId) {
        return reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("REVIEW_NOT_FOUND", "Review not found"));
    }

    private static long requireRevision(Long revision) {
        if (revision == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_REVISION_REQUIRED",
                    "Send the review's moderationRevision with the decision");
        }
        return revision;
    }

    private static ResourceConflictException staleRevision() {
        return new ResourceConflictException("REVIEW_UPDATE_CONFLICT",
                "This review was changed by another request at the same time. Please reload it and try again");
    }

    private static ResourceConflictException notPublished() {
        return new ResourceConflictException("REVIEW_NOT_PUBLISHED", "Only published reviews can be reported");
    }

    private static ResourceConflictException alreadyRemoved() {
        return new ResourceConflictException("REVIEW_ALREADY_REMOVED", "This review has already been removed");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
