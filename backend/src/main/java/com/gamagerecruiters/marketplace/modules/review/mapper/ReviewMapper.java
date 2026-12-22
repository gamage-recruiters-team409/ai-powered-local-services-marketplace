package com.gamagerecruiters.marketplace.modules.review.mapper;

import java.util.List;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewReport;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationEntryResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ProviderReplyResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewReportResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.moderation.ModerationSource;

public final class ReviewMapper {

    private ReviewMapper() {
    }

    public static ReviewResponse toResponse(Review review) {
        return toResponse(review, null);
    }

    /** customerName is only passed for the provider's own list (S11). */
    public static ReviewResponse toResponse(Review review, String customerName) {
        if (review == null) {
            return null;
        }
        return new ReviewResponse(
                review.getId(),
                review.getBookingId(),
                review.getListingId(),
                review.getProviderId(),
                review.getRating(),
                review.getComment(),
                review.getStatus(),
                toReplyResponse(review.getProviderReply()),
                review.isEdited(),
                review.getEditedAt(),
                review.getCreatedAt(),
                customerName,
                removalReason(review)
        );
    }

    public static ModerationReviewResponse toModerationResponse(Review review, String providerName, String customerName) {
        return new ModerationReviewResponse(
                review.getId(),
                review.getBookingId(),
                review.getListingId(),
                review.getProviderId(),
                providerName,
                review.getCustomerId(),
                customerName,
                review.getRating(),
                review.getComment(),
                review.getStatus(),
                review.getModerationFlags() == null ? List.of() : List.copyOf(review.getModerationFlags()),
                review.getOpenReportCount(),
                review.isEdited(),
                toReplyResponseForOwner(review.getProviderReply()),
                removalReason(review),
                review.getCreatedAt(),
                review.getModerationRevision(),
                moderationSource(review).name(),
                review.getAiRiskScore(),
                review.getAiRiskCategory()
        );
    }

    /**
     * Why a review came to the moderators: a rule-based flag wins (RULE_CHECK), then the AI-004 flag (AI_SCORE);
     * a review without flags came in through user reports (USER_REPORT).
     */
    public static ModerationSource moderationSource(Review review) {
        // A waiting reply only counts while the review is published (same rule as the queue criteria, TL F3)
        if (review.getStatus() == ReviewStatus.PUBLISHED
                && review.getProviderReply() != null && review.getProviderReply().isAwaitingModeration()) {
            return ModerationSource.REPLY_CHECK;
        }
        List<ModerationFlag> flags = review.getModerationFlags() == null ? List.of() : review.getModerationFlags();
        if (flags.stream().anyMatch(flag -> flag != ModerationFlag.AI_SCORE)) {
            return ModerationSource.RULE_CHECK;
        }
        if (flags.contains(ModerationFlag.AI_SCORE)) {
            return ModerationSource.AI_SCORE;
        }
        return ModerationSource.USER_REPORT;
    }

    public static ReviewReportResponse toReportResponse(ReviewReport report) {
        return new ReviewReportResponse(
                report.getId(),
                report.getReviewId(),
                report.getReporterRole(),
                report.getReason(),
                report.getDetails(),
                report.getStatus(),
                report.getCreatedAt()
        );
    }

    public static ModerationEntryResponse toEntryResponse(ModerationEntry entry) {
        return new ModerationEntryResponse(
                entry.getAction(),
                entry.getFromStatus(),
                entry.getToStatus(),
                entry.getFlags() == null ? List.of() : List.copyOf(entry.getFlags()),
                entry.getReasonCode(),
                entry.getPublishReason(),
                entry.getUndoneAction(),
                entry.getNote(),
                entry.getActorId(),
                entry.getAt()
        );
    }

    /** The reason shown for a removed review; null for any other status. */
    private static String removalReason(Review review) {
        if (review.getStatus() != ReviewStatus.REMOVED) {
            return null;
        }
        if (review.getRemovalReason() != null) {
            return review.getRemovalReason().getLabel();
        }
        return review.getStatusReason();
    }

    /** Customers and public pages: a hidden reply or one waiting for a moderator is left out. */
    private static ProviderReplyResponse toReplyResponse(ProviderReply reply) {
        if (reply == null || !reply.isPublic()) {
            return null;
        }
        return new ProviderReplyResponse(reply.getText(), reply.getRepliedAt(), false, List.of(), reply.getEditedAt());
    }

    /**
     * The provider (their own reviews) and moderators: a reply waiting for a moderator is included and marked; a
     * hidden reply is still left out (moderators manage hidden replies in the WP09 Admin Console).
     */
    private static ProviderReplyResponse toReplyResponseForOwner(ProviderReply reply) {
        if (reply == null || reply.isHidden()) {
            return null;
        }
        return new ProviderReplyResponse(reply.getText(), reply.getRepliedAt(), reply.isAwaitingModeration(),
                reply.getFlags() == null ? List.of() : List.copyOf(reply.getFlags()), reply.getEditedAt());
    }

    /** S11 – the provider's own review, with their reply even while it waits for a moderator. */
    public static ReviewResponse toProviderResponse(Review review, String customerName) {
        ReviewResponse response = toResponse(review, customerName);
        if (response == null) {
            return null;
        }
        return new ReviewResponse(response.id(), response.bookingId(), response.listingId(), response.providerId(),
                response.rating(), response.comment(), response.status(),
                toReplyResponseForOwner(review.getProviderReply()), response.edited(), response.editedAt(),
                response.createdAt(), response.customerName(), response.removalReason());
    }
}
