package com.gamagerecruiters.marketplace.modules.review.domain;

/** Entries in a review's moderation history (BR-014: moderation actions are recorded). */
public enum ModerationAction {
    /** The automated checks held the review when it was posted or edited (actor: SYSTEM). */
    AUTO_FLAGGED,
    /** A moderator published a held review. */
    PUBLISHED,
    /** A moderator kept a reported review published and closed its reports. */
    REPORTS_DISMISSED,
    /** A moderator removed the review. */
    REMOVED,
    /** A moderator restored a removed review (REMOVED -> PUBLISHED). */
    RESTORED,
    /** A moderator hid the provider's reply (the review itself is unchanged). */
    REPLY_HIDDEN,
    /** A moderator showed a hidden provider reply again. */
    REPLY_RESTORED,
    /** A moderator approved a provider reply held by the automatic checks (it is shown now). */
    REPLY_APPROVED,
    /** A moderator undid their own last decision shortly after making it (the review is back in its earlier state). */
    UNDONE
}
