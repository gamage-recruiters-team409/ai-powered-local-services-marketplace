package com.gamagerecruiters.marketplace.modules.completion.service;

import java.util.List;

/**
 * Completion photo references as the completion service sees them: checked when the provider marks the service
 * completed, and turned into private, expiring links when a completion is returned.
 */
public interface CompletionPhotos {

    /** 400 INVALID_COMPLETION_PHOTO unless every reference was uploaded for this booking by this provider. */
    void requireUploaded(String bookingId, String providerId, List<String> photoRefs);

    /** Expiring links for the stored references (unknown references are left out). */
    List<String> links(String bookingId, List<String> photoRefs);

    /** Unit tests of the completion rules: references are accepted and returned unchanged. */
    static CompletionPhotos passThrough() {
        return new CompletionPhotos() {
            @Override
            public void requireUploaded(String bookingId, String providerId, List<String> photoRefs) {
            }

            @Override
            public List<String> links(String bookingId, List<String> photoRefs) {
                return photoRefs == null ? List.of() : List.copyOf(photoRefs);
            }
        };
    }
}
