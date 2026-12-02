package com.gamagerecruiters.marketplace.modules.moderation.port;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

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
    void messageEligibilityAuthorizesViaParticipantCheckWithoutFlagging() {
        when(messageService.isMessageParticipant("msg-1", "reporter-1")).thenReturn(true);

        assertThatCode(() -> gateway.validateReportEligibility(ContentType.MESSAGE, "msg-1", "reporter-1"))
                .doesNotThrowAnyException();
        verify(messageService).isMessageParticipant("msg-1", "reporter-1");
        // F6-R1: authorization must NOT flag — the flag is applied separately, after the case is stored.
        verify(messageService, never()).reportMessage(any());
        verify(messageService, never()).flagMessage(any(), any());
    }

    @Test
    void nonParticipantReportingAMessageIsRejectedAsUnauthorized() {
        when(messageService.isMessageParticipant("msg-1", "intruder")).thenReturn(false);

        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.MESSAGE, "msg-1", "intruder"))
                .isInstanceOf(AccessDeniedException.class);
        verify(messageService, never()).flagMessage(any(), any());
    }

    @Test
    void flaggingAppliesTheWp06UserReportFlag() {
        gateway.flagReportedContent(ContentType.MESSAGE, "msg-1");
        verify(messageService).flagMessage("msg-1",
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.USER_REPORT);

        // Content types with no WP06 flag are a no-op.
        gateway.flagReportedContent(ContentType.REVIEW, "rev-1");
        gateway.flagReportedContent(ContentType.LISTING, "lst-1");
        verifyNoInteractions(reviewModerationService, listingService);
    }

    @Test
    void reviewAndListingExistenceAreCheckedThroughOwningFacades() {
        gateway.validateReportEligibility(ContentType.REVIEW, "rev-1", "reporter-1");
        gateway.validateReportEligibility(ContentType.LISTING, "lst-1", "reporter-1");
        verify(reviewModerationService).getDetail("rev-1");
        verify(listingService).getListingById("lst-1");
    }

    @Test
    void unsupportedContentTypesAreRejectedWithoutTouchingAnyModule() {
        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.PROVIDER_PROFILE, "p-1", "reporter-1"))
                .isInstanceOf(ReportContentTypeUnsupportedException.class);
        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.COMMENT, "c-1", "reporter-1"))
                .isInstanceOf(ReportContentTypeUnsupportedException.class);
        verifyNoInteractions(messageService, reviewModerationService, listingService);
    }

    @Test
    void genuineDependencyOutageSurfacesAs503NotASilentCase() {
        when(listingService.getListingById("lst-1")).thenThrow(new IllegalStateException("mongo down"));

        assertThatThrownBy(() -> gateway.validateReportEligibility(ContentType.LISTING, "lst-1", "reporter-1"))
                .isInstanceOf(ContentModerationUnavailableException.class);
    }
}
