package com.gamagerecruiters.marketplace.modules.review.dto;

import jakarta.validation.constraints.PositiveOrZero;

/**
 * Undo the moderator's own last decision (toast "Undo").
 *
 * @param revision the review's {@code moderationRevision} returned by that decision; a later change makes the undo
 *                 fail with 409
 */
public record UndoDecisionRequest(
        @PositiveOrZero(message = "The revision must be 0 or more")
        Long revision
) {
}
