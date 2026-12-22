package com.gamagerecruiters.marketplace.modules.booking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Approve / reject / withdraw a reschedule request: {@code requestId} is the id of the request the user saw
 * ({@code pendingReschedule.id}). If the pending request is another one now (the first was withdrawn and replaced),
 * the decision is refused with 409 RESCHEDULE_REQUEST_CHANGED and nothing changes.
 */
public record RescheduleDecisionRequest(
        @NotBlank(message = "requestId is required")
        @Size(max = 64, message = "requestId must be at most 64 characters")
        String requestId
) {
}
