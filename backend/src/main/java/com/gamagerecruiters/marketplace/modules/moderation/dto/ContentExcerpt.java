package com.gamagerecruiters.marketplace.modules.moderation.dto;

/**
 * A read-only excerpt of the reported content, fetched from its owning module's {@code getXForModeration} facade. When
 * the owning module is unavailable or the content no longer exists, {@code available} is false and the text fields are
 * null — the case still shows, honestly flagged as having no live content (no fabricated text).
 *
 * @param available  true when the owning module returned the content
 * @param contentType the content type, echoed for the UI
 * @param excerpt    the content text (a message body, review comment, or listing title + description), may be null
 * @param authorId   the id of the content's author / owner, may be null
 * @param status     the content's current status in its owning module (e.g. VISIBLE, HIDDEN, PUBLISHED), may be null
 */
public record ContentExcerpt(
        boolean available,
        String contentType,
        String excerpt,
        String authorId,
        String status
) {
    public static ContentExcerpt unavailable(String contentType) {
        return new ContentExcerpt(false, contentType, null, null, null);
    }
}
