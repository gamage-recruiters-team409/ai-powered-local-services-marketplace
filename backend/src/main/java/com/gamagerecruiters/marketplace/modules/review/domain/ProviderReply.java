package com.gamagerecruiters.marketplace.modules.review.domain;

import java.time.Instant;

/**
 * The provider's single public reply to a review (FR-REV-005).
 * A moderator can hide it (kept for the history, never deleted) and restore it; a hidden reply is not shown to
 * customers or on public pages, and the provider cannot change it.
 */
public class ProviderReply {

    private String text;
    private Instant repliedAt;
    private boolean hidden;
    private Instant hiddenAt;
    private String hiddenBy;
    private RemovalReason hiddenReason;

    public ProviderReply() {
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
