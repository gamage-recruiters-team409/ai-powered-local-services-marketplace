package com.gamagerecruiters.marketplace.modules.review.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The provider's single public reply to a review (FR-REV-005).
 * A moderator can hide it (kept for the history, never deleted) and restore it; a hidden reply is not shown to
 * customers or on public pages, and the provider cannot change it.
 *
 * <p>A reply with contact details, a link, blocked words or a high AI-004 score is held when it is posted
 * ({@code awaitingModeration}, with the {@code flags} found): only the provider and moderators see it until a
 * moderator approves it (shown) or hides it. A flag never decides by itself (BR-016).
 *
 * <p>The provider may edit the reply (TL decision RC-03, 15/12/2026): an edit replaces the text, keeps the first
 * {@code repliedAt}, sets {@code editedAt} and goes through the same automatic checks again.
 *
 * <p>{@code customerNotifiedAt}: when the customer was told about the reply (REVIEW_REPLY_POSTED). It is set once,
 * atomically, the first time the reply is public, and is kept through every later edit, hold and approval, so the
 * customer is notified only once in the reply's whole lifetime (TL review F1 on PR #115).
 *
 * <p>{@code notificationTracked}: true on every reply written since {@code customerNotifiedAt} exists. A reply
 * without it (false / missing) was stored before, when a public reply was announced at once; only such a legacy reply
 * may be treated as already notified. A tracked public reply with no {@code customerNotifiedAt} is still waiting for
 * its first notification claim (TL review F1, remaining gap).
 */
public class ProviderReply {

    private String text;
    private Instant repliedAt;
    private Instant editedAt;
    private Instant customerNotifiedAt;
    private boolean notificationTracked;
    private boolean hidden;
    private Instant hiddenAt;
    private String hiddenBy;
    private RemovalReason hiddenReason;
    private boolean awaitingModeration;
    private List<ModerationFlag> flags = new ArrayList<>();

    public ProviderReply() {
    }

    public boolean isAwaitingModeration() {
        return awaitingModeration;
    }

    public void setAwaitingModeration(boolean awaitingModeration) {
        this.awaitingModeration = awaitingModeration;
    }

    public List<ModerationFlag> getFlags() {
        return flags;
    }

    public void setFlags(List<ModerationFlag> flags) {
        this.flags = flags;
    }

    /** Shown to customers and on public pages: not hidden and not waiting for a moderator. */
    public boolean isPublic() {
        return !hidden && !awaitingModeration;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public Instant getRepliedAt() {
        return repliedAt;
    }

    /** When the provider last edited the reply; null when it was never edited. */
    public Instant getEditedAt() {
        return editedAt;
    }

    public void setEditedAt(Instant editedAt) {
        this.editedAt = editedAt;
    }

    /** When the customer was notified about this reply; null while it has never been public. */
    public Instant getCustomerNotifiedAt() {
        return customerNotifiedAt;
    }

    public void setCustomerNotifiedAt(Instant customerNotifiedAt) {
        this.customerNotifiedAt = customerNotifiedAt;
    }

    /** True when the reply was written with notification tracking; false for a reply stored before it existed. */
    public boolean isNotificationTracked() {
        return notificationTracked;
    }

    public void setNotificationTracked(boolean notificationTracked) {
        this.notificationTracked = notificationTracked;
    }

    public void setRepliedAt(Instant repliedAt) {
        this.repliedAt = repliedAt;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public Instant getHiddenAt() {
        return hiddenAt;
    }

    public void setHiddenAt(Instant hiddenAt) {
        this.hiddenAt = hiddenAt;
    }

    public String getHiddenBy() {
        return hiddenBy;
    }

    public void setHiddenBy(String hiddenBy) {
        this.hiddenBy = hiddenBy;
    }

    public RemovalReason getHiddenReason() {
        return hiddenReason;
    }

    public void setHiddenReason(RemovalReason hiddenReason) {
        this.hiddenReason = hiddenReason;
    }
}
