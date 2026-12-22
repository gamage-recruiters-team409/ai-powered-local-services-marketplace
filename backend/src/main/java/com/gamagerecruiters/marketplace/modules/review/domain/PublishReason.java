package com.gamagerecruiters.marketplace.modules.review.domain;

/**
 * Reason a moderator gives when publishing a held review or keeping a reported one (S16). Required for both
 * decisions and saved in the moderation history (audit); it is not shown to the customer.
 */
public enum PublishReason {
    NO_POLICY_VIOLATION("Checked – no policy violation"),
    AUTOMATIC_CHECK_WRONG("The automatic check was wrong"),
    REPORTS_NOT_VALID("The user reports are not valid"),
    ACCEPTABLE_IN_CONTEXT("Acceptable in this context"),
    OTHER("Other – see the details");

    private final String label;

    PublishReason(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
