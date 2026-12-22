package com.gamagerecruiters.marketplace.modules.review.dto;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Moderator restores a removed review (REMOVED -> PUBLISHED).
 *
 * @param note     optional internal note
 * @param revision the review's {@code moderationRevision} the moderator saw; required, so a decision based on an
 *                 older state is rejected with 409
 */
public record RestoreReviewRequest(
        @Size(max = 500, message = "The note must not exceed 500 characters")
        String note,
        @PositiveOrZero(message = "The revision must be 0 or more")
        Long revision
) {
}
