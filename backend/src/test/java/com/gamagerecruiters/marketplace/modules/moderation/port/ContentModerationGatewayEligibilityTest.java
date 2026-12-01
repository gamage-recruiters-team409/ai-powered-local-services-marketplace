package com.gamagerecruiters.marketplace.modules.moderation.port;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService;

/** F1: report-eligibility is validated through each owning module before a moderation case is created. */
class ContentModerationGatewayEligibilityTest {

    private final MessageService messageService = mock(MessageService.class);
    private final ReviewModerationService reviewModerationService = mock(ReviewModerationService.class);
    private final ListingService listingService = mock(ListingService.class);

    private final ContentModerationGateway gateway =
            new ContentModerationGateway(messageService, reviewModerationService, listingService);

    @Test
    void messageReportGoesThroughWp06ParticipantContract() {
        assertThatCode(() -> gateway.validateReportEligibility(ContentType.MESSAGE, "msg-1"))
                .doesNotThrowAnyException();
        verify(messageService).reportMessage("msg-1");
    }

    @Test
    void nonParticipantReportingAMessageIsRejectedAsUnauthorized() {
        doThrow(new AccessDeniedException("not a participant"))
                .when(messageService).reportMessage("msg-1");

        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.MESSAGE, "msg-1"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void reportingANonexistentMessageIsRejectedAsNotFound() {
        doThrow(new ResourceNotFoundException("MESSAGE_NOT_FOUND", "Message not found"))
                .when(messageService).reportMessage("gone");

        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.MESSAGE, "gone"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void reviewAndListingExistenceAreCheckedThroughOwningFacades() {
        gateway.validateReportEligibility(ContentType.REVIEW, "rev-1");
        gateway.validateReportEligibility(ContentType.LISTING, "lst-1");
        verify(reviewModerationService).getDetail("rev-1");
        verify(listingService).getListingById("lst-1");
    }

    @Test
    void unsupportedContentTypesAreRejectedWithoutTouchingAnyModule() {
        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.PROVIDER_PROFILE, "p-1"))
                .isInstanceOf(ReportContentTypeUnsupportedException.class);
        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.COMMENT, "c-1"))
                .isInstanceOf(ReportContentTypeUnsupportedException.class);
        verifyNoInteractions(messageService, reviewModerationService, listingService);
    }

    @Test
    void genuineDependencyOutageSurfacesAs503NotASilentCase() {
        when(listingService.getListingById("lst-1")).thenThrow(new IllegalStateException("mongo down"));

        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.LISTING, "lst-1"))
                .isInstanceOf(ContentModerationUnavailableException.class);
    }
}
