package com.gamagerecruiters.marketplace.modules.review.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;

/**
 * The provider's reply. {@code awaitingModeration}: held by the automatic checks – only the provider and moderators
 * get it (customers and public pages do not), with the {@code flags} found.
 */
public record ProviderReplyResponse(
        String text,
        Instant repliedAt,
        boolean awaitingModeration,
        List<ModerationFlag> flags
) {

    /** A public reply (not waiting for a moderator). */
    public ProviderReplyResponse(String text, Instant repliedAt) {
        this(text, repliedAt, false, List.of());
    }
}
