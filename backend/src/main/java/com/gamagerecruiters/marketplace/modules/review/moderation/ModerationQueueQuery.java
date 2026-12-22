package com.gamagerecruiters.marketplace.modules.review.moderation;

import java.time.Instant;

/**
 * S14 queue request: tab, filters (source, star rating, submitted between {@code from} inclusive and {@code to}
 * exclusive, free-text search on the review text and the customer / provider name) and the page.
 * Null filters mean "any".
 */
public record ModerationQueueQuery(
        ModerationQueueTab tab,
        ModerationSource source,
        Integer rating,
        Instant from,
        Instant to,
        String search,
        int page,
        int size
) {

    public ModerationQueueQuery {
        tab = tab == null ? ModerationQueueTab.PENDING : tab;
        source = source == null ? ModerationSource.ALL : source;
        search = search == null || search.isBlank() ? null : search.trim();
    }

    /** The same filters for another tab (used for the tab counts). */
    public ModerationQueueQuery withTab(ModerationQueueTab otherTab) {
        return new ModerationQueueQuery(otherTab, source, rating, from, to, search, page, size);
    }
}
