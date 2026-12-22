package com.gamagerecruiters.marketplace.modules.review.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.RemovalReason;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewAiScore;

/**
 * Atomic conditional updates for reviews (concurrency protection).
 *
 * <p>Each method is one MongoDB {@code findAndModify}: the business conditions are part of the
 * query, and only the fields that the action owns are written ({@code $set}). So a customer edit
 * and a provider reply sent at the same time can never overwrite each other's fields, and a stale
 * edit cannot slip in after the provider has replied. No new field or migration is needed.
 */
@Component
public class ReviewAtomicUpdates {

    private final MongoTemplate mongoTemplate;

    public ReviewAtomicUpdates(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * Applies a customer edit only if, at that moment, the review still belongs to the customer,
     * is not REMOVED, has no provider reply, and was created at or after {@code editableFrom}
     * (a review without createdAt never matches). It also writes the result of the automated checks on the
     * new text (FR-REV-003): the new status (PUBLISHED, or AWAITING_MODERATION when flagged), the flags,
     * and an AUTO_FLAGGED history entry when {@code autoFlagEntry} is not null. The moderation revision goes up,
     * so a moderator decision based on the old text is rejected.
     *
     * <p>The advisory AI-004 assessment of exactly this text ({@code aiScore}, computed before the update) is
     * written in the same atomic update (TL F2): the stored score and category always belong to the stored comment
     * and revision, and a slower assessment of an earlier edit can never overwrite a newer one. A null
     * {@code aiScore} (not scored) clears the metadata of the previous text.
     *
     * @return the updated review, or empty when any condition no longer holds
     */
    public Optional<Review> applyCustomerEdit(String reviewId, String customerId, int rating, String comment,
                                              Instant editableFrom, Instant now, ReviewStatus newStatus,
                                              List<ModerationFlag> flags, ModerationEntry autoFlagEntry,
                                              ReviewAiScore aiScore) {
        Query query = new Query(Criteria.where("id").is(reviewId)
                .and("customerId").is(customerId)
                .and("status").ne(ReviewStatus.REMOVED.name())
                .and("providerReply").is(null)
                .and("createdAt").gte(editableFrom));

        Update update = new Update()
                .set("rating", rating)
                .set("edited", true)
                .set("editedAt", now)
                .set("updatedAt", now)
                .set("status", newStatus)
                .set("moderationFlags", flags)
                .inc("moderationRevision", 1);
        if (autoFlagEntry != null) {
            update.push("moderationHistory", autoFlagEntry);
        }
        if (comment == null) {
            update.unset("comment");
        } else {
            update.set("comment", comment);
        }
        if (aiScore == null) {
            update.unset("aiRiskScore").unset("aiRiskCategory");
        } else {
            update.set("aiRiskScore", aiScore.score()).set("aiRiskCategory", aiScore.category());
        }

        return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Adds or replaces the provider's single reply only if the review still belongs to the
     * provider and is PUBLISHED and the reply is not hidden by a moderator. Only {@code providerReply},
     * {@code updatedAt} and {@code moderationRevision} (+1) are written, so the customer's rating and comment are
     * never touched.
     *
     * @return the updated review, or empty when any condition no longer holds
     */
    public Optional<Review> applyProviderReply(String reviewId, String providerId, ProviderReply reply, Instant now) {
        return applyProviderReply(reviewId, providerId, reply, reply.getCustomerNotifiedAt(), now);
    }

    /**
     * Same as {@link #applyProviderReply(String, String, ProviderReply, Instant)}, and only while the stored reply's
     * {@code customerNotifiedAt} is still {@code expectedNotifiedAt} (what the provider's request read). A notification
     * recorded meanwhile (e.g. a moderator approved the held reply) makes this write match nothing (409), so an edit
     * can never erase the record that the customer was already notified (TL review F1 on PR #115).
     */
    public Optional<Review> applyProviderReply(String reviewId, String providerId, ProviderReply reply,
                                               Instant expectedNotifiedAt, Instant now) {
        Query query = new Query(Criteria.where("id").is(reviewId)
                .and("providerId").is(providerId)
                .and("status").is(ReviewStatus.PUBLISHED.name())
                // A reply hidden by a moderator cannot be replaced by the provider
                .and("providerReply.hidden").ne(true)
                .and("providerReply.customerNotifiedAt").is(expectedNotifiedAt));

        // A new or changed reply changes what a moderator reviews: older hide/restore decisions become stale (TL R1)
        Update update = new Update()
                .set("providerReply", reply)
                .set("updatedAt", now)
                .inc("moderationRevision", 1);

        return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Records that the customer is being notified about the reply, only if the reply is public (not hidden, not
     * waiting for a moderator) and the customer has never been notified about it. Exactly one caller can win this
     * update, so REVIEW_REPLY_POSTED is sent once per reply, whatever edits and moderator approvals happen (TL F1).
     * Bookkeeping only: the moderation revision and updatedAt are not changed.
     *
     * @return the review when this caller must send the notification, or empty when it was already sent or the reply
     *         is not public
     */
    public Optional<Review> claimReplyNotification(String reviewId, Instant now) {
        Query query = new Query(Criteria.where("id").is(reviewId)
                .and("status").is(ReviewStatus.PUBLISHED.name())
                .and("providerReply").ne(null)
                .and("providerReply.hidden").ne(true)
                .and("providerReply.awaitingModeration").ne(true)
                .and("providerReply.customerNotifiedAt").is(null));
        Update update = new Update().set("providerReply.customerNotifiedAt", now);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Hides or shows the provider's reply, only if the review is still at {@code expectedRevision} (what the moderator
     * saw) and the reply is currently in the opposite state. The revision goes up and the decision is recorded.
     *
     * @return the updated review, or empty when the revision or the reply's state changed meanwhile
     */
    public Optional<Review> applyReplyModeration(String reviewId, long expectedRevision, boolean hide,
                                                 RemovalReason reason, String moderatorId, ModerationEntry entry,
                                                 Instant now) {
        Criteria criteria = Criteria.where("id").is(reviewId).and("providerReply").ne(null);
        criteria = expectedRevision == 0
                ? criteria.and("moderationRevision").in(0L, null)
                : criteria.and("moderationRevision").is(expectedRevision);
        criteria = hide
                ? criteria.and("providerReply.hidden").ne(true)
                : criteria.and("providerReply.hidden").is(true);
        Update update = new Update()
                .set("providerReply.hidden", hide)
                .set("updatedAt", now)
                .inc("moderationRevision", 1)
                .push("moderationHistory", entry);
        if (hide) {
            // Hiding also settles a reply that was waiting for a moderator
            update.set("providerReply.awaitingModeration", false)
                    .set("providerReply.hiddenAt", now)
                    .set("providerReply.hiddenBy", moderatorId)
                    .set("providerReply.hiddenReason", reason);
        } else {
            update.unset("providerReply.hiddenAt").unset("providerReply.hiddenBy").unset("providerReply.hiddenReason");
        }
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(criteria), update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Approves a provider reply held by the automatic checks: it becomes visible. Only while the reply is still
     * waiting and not hidden, and the review is still at {@code expectedRevision}.
     *
     * @return the updated review, or empty when the revision or the reply's state changed meanwhile
     */
    public Optional<Review> applyReplyApproval(String reviewId, long expectedRevision, ModerationEntry entry,
                                               Instant now) {
        Criteria criteria = Criteria.where("id").is(reviewId)
                .and("providerReply.awaitingModeration").is(true)
                .and("providerReply.hidden").ne(true)
                .and("moderationRevision").is(expectedRevision);
        Update update = new Update()
                .set("providerReply.awaitingModeration", false)
                .set("updatedAt", now)
                .inc("moderationRevision", 1)
                .push("moderationHistory", entry);
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(criteria), update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Counts a new user report, only while the review is PUBLISHED (FR-REV-003). The moderation revision goes up,
     * so a moderator who has not seen this report cannot dismiss it unknowingly.
     *
     * @return the updated review, or empty when the review is no longer published
     */
    public Optional<Review> addOpenReport(String reviewId, Instant now) {
        Query query = new Query(Criteria.where("id").is(reviewId).and("status").is(ReviewStatus.PUBLISHED.name()));
        Update update = new Update().inc("openReportCount", 1).inc("moderationRevision", 1).set("updatedAt", now);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Applies a moderator decision only if the review is still at {@code expectedRevision} (the revision the
     * moderator saw) and in {@code expectedStatus} (and, when {@code requireOpenReports}, still has open reports).
     * Every decision, new report and customer edit increases the revision, so two decisions based on the same
     * state can never both succeed, including decisions that keep the status (dismissing reports on a PUBLISHED
     * review). A moderator can still decide again after reloading the review (new revision).
     * Sets the new status and reason, clears the open report counter, increases the revision and appends the
     * history entry.
     *
     * @return the updated review, or empty when the review changed in the meantime
     */
    public Optional<Review> applyModerationDecision(String reviewId, long expectedRevision, ReviewStatus expectedStatus,
                                                    boolean requireOpenReports, ReviewStatus newStatus,
                                                    RemovalReason removalReason, ModerationEntry entry, Instant now) {
        Criteria criteria = Criteria.where("id").is(reviewId).and("status").is(expectedStatus.name());
        criteria = expectedRevision == 0
                // Reviews stored before the field existed have no moderationRevision: they are revision 0
                ? criteria.and("moderationRevision").in(0L, null)
                : criteria.and("moderationRevision").is(expectedRevision);
        if (requireOpenReports) {
            criteria = criteria.and("openReportCount").gt(0);
        }
        Update update = new Update()
                .set("status", newStatus)
                .set("openReportCount", 0)
                .set("updatedAt", now)
                .inc("moderationRevision", 1)
                .push("moderationHistory", entry);
        if (removalReason != null) {
            update.set("removalReason", removalReason).set("statusReason", removalReason.getLabel());
        } else if (expectedStatus == ReviewStatus.REMOVED) {
            // Restore: the removal reason no longer applies
            update.unset("removalReason").unset("statusReason");
        }
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(criteria), update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }

    /**
     * Undoes a moderator's last decision in one conditional update: only if the review still has the revision and
     * status that decision produced. Sets the earlier status, the removal reason that applies to it (null clears
     * it), the number of re-opened reports, and appends the UNDONE history entry.
     *
     * @return the updated review, or empty when it changed meanwhile
     */
    public Optional<Review> applyUndo(String reviewId, long expectedRevision, ReviewStatus expectedStatus,
                                      ReviewStatus newStatus, RemovalReason removalReason, int reopenedReports,
                                      ModerationEntry entry, Instant now) {
        Criteria criteria = Criteria.where("id").is(reviewId)
                .and("status").is(expectedStatus.name())
                .and("moderationRevision").is(expectedRevision);
        Update update = new Update()
                .set("status", newStatus)
                .set("openReportCount", reopenedReports)
                .set("updatedAt", now)
                .inc("moderationRevision", 1)
                .push("moderationHistory", entry);
        if (removalReason != null) {
            update.set("removalReason", removalReason).set("statusReason", removalReason.getLabel());
        } else {
            update.unset("removalReason").unset("statusReason");
        }
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(criteria), update,
                FindAndModifyOptions.options().returnNew(true), Review.class));
    }
}
