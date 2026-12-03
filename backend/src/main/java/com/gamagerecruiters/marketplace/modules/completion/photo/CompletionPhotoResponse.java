package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Instant;

/**
 * Result of a photo upload.
 *
 * @param photoRef  send this in {@code photoUrls} of mark-completed
 * @param url       a private preview link that stops working at {@code expiresAt}
 */
public record CompletionPhotoResponse(String photoRef, String url, Instant expiresAt) {
}
