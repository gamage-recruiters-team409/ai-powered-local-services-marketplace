package com.gamagerecruiters.marketplace.modules.moderation.port;

import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Thrown when a report targets a content type that has no owning-module eligibility/ownership contract wired yet
 * (PROVIDER_PROFILE, COMMENT). The report is rejected (422) rather than silently creating an actionable moderation
 * case that no moderator could ever act on. Distinct from {@link ContentModerationUnavailableException} (503), which
 * means a wired dependency failed transiently.
 */
public class ReportContentTypeUnsupportedException extends ApiException {

    public ReportContentTypeUnsupportedException(String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "REPORT_CONTENT_TYPE_UNSUPPORTED", message);
    }
}
