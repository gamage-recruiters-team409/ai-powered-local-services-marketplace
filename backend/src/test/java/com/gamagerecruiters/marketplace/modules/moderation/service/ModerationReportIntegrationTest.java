package com.gamagerecruiters.marketplace.modules.moderation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiInteractionLogRepository;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiModerationScorer;
import com.gamagerecruiters.marketplace.modules.moderation.ai.PiiRedactor;
import com.gamagerecruiters.marketplace.modules.moderation.ai.RuleBasedAiModerationAdapter;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationActionType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;
import com.gamagerecruiters.marketplace.modules.moderation.dto.CreateReportRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ReportAcknowledgementResponse;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationGateway;
import com.gamagerecruiters.marketplace.modules.moderation.repository.ModerationCaseRepository;

/**
 * F4 integration regression test:
 * Customer reports a message -> WP06 eligibility & flag -> moderation case created ->
 * case appears in moderator queue -> moderator decision updates owning message.
 */
class ModerationReportIntegrationTest {

    private final ModerationCaseRepository repository = mock(ModerationCaseRepository.class);
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final MessageService messageService = mock(MessageService.class);
    private final AiInteractionLogRepository logRepository = mock(AiInteractionLogRepository.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void f4_customerReportCreatesCaseAppearsInQueueAndDecisionUpdatesOwningMessage() {
        ContentModerationGateway gateway = new ContentModerationGateway(messageService, null, null);
        AiModerationScorer scorer = new AiModerationScorer(
                new RuleBasedAiModerationAdapter(), new PiiRedactor(), logRepository, settings,
                true, 0.60, 0.85);
        ModerationService service = new ModerationService(repository, mongoTemplate, gateway, scorer, clock);

        String messageId = "msg-100";
        String customerId = "cust-1";
        String moderatorId = "mod-1";

        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                ContentType.MESSAGE, messageId, customerId, CaseStatus.PENDING)).thenReturn(Optional.empty());
        when(messageService.isMessageParticipant(messageId, customerId)).thenReturn(true); // WP06 authorization
        ModerationMessageResponse msgResponse = new ModerationMessageResponse(
                messageId, "conv-1", "book-1", "list-1", "prov-1", "call me 0771234567",
                MessageStatus.VISIBLE, true,
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.USER_REPORT,
                null, null, null, clock.instant());
        when(messageService.getMessageForReport(messageId)).thenReturn(msgResponse);
        when(messageService.getMessageForModeration(messageId)).thenReturn(msgResponse);
        when(repository.insert(any(ModerationCase.class))).thenAnswer(inv -> {
            ModerationCase c = inv.getArgument(0);
            if (c.getId() == null) {
                try {
                    var f = ModerationCase.class.getDeclaredField("id");
                    f.setAccessible(true);
                    f.set(c, "case-100");
                } catch (Exception ignored) { }
            }
            return c;
        });
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. Customer reports message -> WP06 participant check authorizes, case is created, then the message is flagged
        ReportAcknowledgementResponse ack = service.report(customerId,
                new CreateReportRequest(ContentType.MESSAGE, messageId, "Contact sharing", "Sharing phone"));
        assertThat(ack.reportId()).isEqualTo("case-100");
        assertThat(ack.status()).isEqualTo(CaseStatus.PENDING);
        verify(messageService).isMessageParticipant(messageId, customerId);
        verify(messageService).flagMessage(messageId,
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.USER_REPORT);

        // 2. Case appears in moderator queue
        ModerationCase created = ModerationCase.open(ContentType.MESSAGE, messageId, "prov-1", customerId,
                FlagSource.USER_REPORT, "Contact sharing", "Sharing phone", clock.instant());
        when(mongoTemplate.count(any(Query.class), org.mockito.ArgumentMatchers.eq(ModerationCase.class)))
                .thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), org.mockito.ArgumentMatchers.eq(ModerationCase.class)))
                .thenReturn(List.of(created));
        when(settings.getDouble(any(), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(0.60);

        var queue = service.getQueue(CaseStatus.PENDING, ContentType.MESSAGE, null, null, 0, 20);
        assertThat(queue.totalElements()).isEqualTo(1L);
        assertThat(queue.content().get(0).contentRef()).isEqualTo(messageId);

        // 2b. Dashboard Pending count reflects the new PENDING case (counts read from moderation_cases).
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(org.bson.Document.class)))
                .thenReturn(new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                        List.of(), new org.bson.Document()));
        when(messageService.listFlaggedMessages(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse(
                        List.of(), 0, 1, 1L, 1));
        var dashboard = service.dashboard();
        assertThat(dashboard.pendingCount()).isEqualTo(1L);

        // 3. Moderator hides message -> owning WP06 messageService.hideMessage() is invoked
        when(repository.findById("case-100")).thenReturn(Optional.of(created));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);
        ModerationCaseDetailResponse detail = service.decide(moderatorId, "case-100",
                new ModerationDecisionRequest(ModerationActionType.HIDE, "Policy violation", "Hidden"));

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        verify(messageService).hideMessage(messageId, moderatorId, "Policy violation");
    }

    @Test
    void reviewReportCreatesCaseAppearsInQueueAndIncrementsDashboardPending() {
        var reviewModerationService = mock(
                com.gamagerecruiters.marketplace.modules.review.moderation.ReviewModerationService.class);
        ContentModerationGateway gateway = new ContentModerationGateway(messageService, reviewModerationService, null);
        AiModerationScorer scorer = new AiModerationScorer(
                new RuleBasedAiModerationAdapter(), new PiiRedactor(), logRepository, settings,
                true, 0.60, 0.85);
        when(settings.getDouble(any(), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(0.60);
        ModerationService service = new ModerationService(repository, mongoTemplate, gateway, scorer, clock);

        String reviewId = "rev-200";
        String customerId = "cust-9";

        var reviewView = new com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewResponse(
                reviewId, "book-9", "list-9", "prov-9", "Pat Provider", "author-9", "Chris Customer",
                2, "terrible, call me on 0771234567", com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus.PUBLISHED,
                List.of(), 0, false, null, null, clock.instant(), 3L,
                "USER_REPORT", null, null);
        var reviewDetail = new com.gamagerecruiters.marketplace.modules.review.dto.ModerationReviewDetailResponse(
                reviewView, List.of(), List.of());
        // Eligibility gate + excerpt both resolve the review through the WP08 read facade.
        when(reviewModerationService.getDetail(reviewId)).thenReturn(reviewDetail);

        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                ContentType.REVIEW, reviewId, customerId, CaseStatus.PENDING)).thenReturn(Optional.empty());
        when(repository.insert(any(ModerationCase.class))).thenAnswer(inv -> {
            ModerationCase c = inv.getArgument(0);
            if (c.getId() == null) {
                try {
                    var f = ModerationCase.class.getDeclaredField("id");
                    f.setAccessible(true);
                    f.set(c, "case-200");
                } catch (Exception ignored) { }
            }
            return c;
        });

        // 1. Customer reports the review -> a PENDING moderation case is created (no WP08 mutation; review stays visible).
        ReportAcknowledgementResponse ack = service.report(customerId,
                new CreateReportRequest(ContentType.REVIEW, reviewId, "CONTACT_DETAILS", "Shared a phone number"));
        assertThat(ack.reportId()).isEqualTo("case-200");
        assertThat(ack.status()).isEqualTo(CaseStatus.PENDING);

        // 2. Case appears in the moderator Reported-content queue.
        ModerationCase created = ModerationCase.open(ContentType.REVIEW, reviewId, "author-9", customerId,
                FlagSource.USER_REPORT, "CONTACT_DETAILS", "Shared a phone number", clock.instant());
        when(mongoTemplate.count(any(Query.class), org.mockito.ArgumentMatchers.eq(ModerationCase.class)))
                .thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), org.mockito.ArgumentMatchers.eq(ModerationCase.class)))
                .thenReturn(List.of(created));

        var queue = service.getQueue(CaseStatus.PENDING, ContentType.REVIEW, null, null, 0, 20);
        assertThat(queue.totalElements()).isEqualTo(1L);
        assertThat(queue.content().get(0).contentRef()).isEqualTo(reviewId);

        // 3. Dashboard Pending count reflects the new PENDING case.
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(org.bson.Document.class)))
                .thenReturn(new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                        List.of(), new org.bson.Document()));
        when(messageService.listFlaggedMessages(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse(
                        List.of(), 0, 1, 0L, 1));
        var dashboard = service.dashboard();
        assertThat(dashboard.pendingCount()).isEqualTo(1L);

        // The review report never mutates WP08 (no hide/remove on a report).
        org.mockito.Mockito.verify(reviewModerationService, org.mockito.Mockito.never())
                .remove(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        any(com.gamagerecruiters.marketplace.modules.review.dto.RemoveReviewRequest.class));
    }

    @Test
    void reportingContactSharingMessageAttachesHighRuleBasedScoreWithOffPlatformSignal() {
        ContentModerationGateway gateway = new ContentModerationGateway(messageService, null, null);
        AiModerationScorer scorer = new AiModerationScorer(
                new RuleBasedAiModerationAdapter(), new PiiRedactor(), logRepository, settings,
                true, 0.60, 0.85);
        when(settings.getDouble("ai_flag_threshold", 0.60)).thenReturn(0.60);
        when(settings.getDouble("ai_high_risk_threshold", 0.85)).thenReturn(0.85);
        ModerationService service = new ModerationService(repository, mongoTemplate, gateway, scorer, clock);

        String messageId = "msg-contact-1";
        String customerId = "cust-1";
        String body = "whatsapp me on 077 123 4567 for a cheaper direct deal";
        ModerationMessageResponse msgResponse = new ModerationMessageResponse(
                messageId, "conv-1", "book-1", "list-1", "prov-1", body,
                MessageStatus.VISIBLE, false, null, null, null, null, clock.instant());

        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                ContentType.MESSAGE, messageId, customerId, CaseStatus.PENDING)).thenReturn(Optional.empty());
        when(messageService.isMessageParticipant(messageId, customerId)).thenReturn(true);
        when(messageService.getMessageForReport(messageId)).thenReturn(msgResponse);
        when(messageService.getMessageForModeration(messageId)).thenReturn(msgResponse);

        org.mockito.ArgumentCaptor<ModerationCase> caseCaptor = org.mockito.ArgumentCaptor.forClass(ModerationCase.class);
        when(repository.insert(caseCaptor.capture())).thenAnswer(inv -> {
            ModerationCase c = inv.getArgument(0);
            try {
                var f = ModerationCase.class.getDeclaredField("id");
                f.setAccessible(true);
                f.set(c, "case-contact-1");
            } catch (Exception ignored) { }
            return c;
        });

        ReportAcknowledgementResponse ack = service.report(customerId,
                new CreateReportRequest(ContentType.MESSAGE, messageId, "Contact sharing", null));

        assertThat(ack.status()).isEqualTo(CaseStatus.PENDING);

        ModerationCase savedCase = caseCaptor.getValue();
        assertThat(savedCase.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(savedCase.getAiScore()).isGreaterThanOrEqualTo(0.85);
        assertThat(savedCase.getRiskLevel()).isEqualTo("HIGH_RISK");
        assertThat(savedCase.getCategory()).isEqualTo("CONTACT_SHARING");
        assertThat(savedCase.getAiPath()).isEqualTo("rule-based");
        assertThat(savedCase.getAiSignals()).isNotNull();
        assertThat(savedCase.getAiSignals().regexMatched()).isTrue();
        assertThat(savedCase.getAiSignals().regexScore()).isGreaterThanOrEqualTo(0.85);
        assertThat(savedCase.getAiSignals().regexHits()).contains("PHONE", "WHATSAPP", "CASH_DISCOUNT");

        verify(logRepository).insert(any(com.gamagerecruiters.marketplace.modules.moderation.ai.AiInteractionLog.class));

        when(repository.findById("case-contact-1")).thenReturn(Optional.of(savedCase));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);
        ModerationCaseDetailResponse detail = service.getDetail("case-contact-1");
        assertThat(detail.aiAssistance().available()).isTrue();
        assertThat(detail.aiAssistance().score()).isEqualTo(savedCase.getAiScore());
        assertThat(detail.aiAssistance().riskLevel()).isEqualTo("HIGH_RISK");
        assertThat(detail.aiAssistance().category()).isEqualTo("CONTACT_SHARING");
        assertThat(detail.aiAssistance().path()).isEqualTo("rule-based");
        assertThat(detail.aiAssistance().regexMatched()).isTrue();
        assertThat(detail.aiAssistance().regexHits()).contains("PHONE", "WHATSAPP", "CASH_DISCOUNT");
    }
}
