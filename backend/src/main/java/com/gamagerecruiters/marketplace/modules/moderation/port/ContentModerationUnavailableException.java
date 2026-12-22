package com.gamagerecruiters.marketplace.modules.moderation.port;

import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Thrown when the owning module cannot act on a HIDE decision — the content type has no wired take-down action
 * (PROVIDER_PROFILE, COMMENT) or the owning module's call failed. The case is NOT marked HIDDEN when this is thrown.
 */
public class ContentModerationUnavailableException extends ApiException {

    public ContentModerationUnavailableException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "CONTENT_MODERATION_UNAVAILABLE", message);
    }
}
