package com.gamagerecruiters.marketplace.modules.moderation.dto;

import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationActionType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A moderator's decision on a pending case (PATCH /moderation/{id}). The note is always required so every decision is
 * explained in the audit trail; {@code reason} is an optional structured reason code.
 *
 * @param action HIDE (take the content down via its owning module) or REJECT (report not upheld, content stays)
 * @param reason optional structured reason code
 * @param note   required free-text explanation (recorded in the audit log and on the case)
 */
public record ModerationDecisionRequest(
        @NotNull(message = "action is required")
        ModerationActionType action,

        @Size(max = 100, message = "reason must not exceed 100 characters")
        String reason,

        @NotBlank(message = "A note explaining the decision is required")
        @Size(max = 500, message = "The note must not exceed 500 characters")
        String note
) {
}
