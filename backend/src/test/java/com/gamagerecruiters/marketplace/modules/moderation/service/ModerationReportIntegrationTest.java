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
        when(messageService.getMessageForModeration(messageId)).thenReturn(
                new ModerationMessageResponse(messageId, "conv-1", "book-1", "list-1", "prov-1", "call me 0771234567",
                        MessageStatus.VISIBLE, true,
                        com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.USER_REPORT,
                        null, null, null, clock.instant()));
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

        // 3. Moderator hides message -> owning WP06 messageService.hideMessage() is invoked
        when(repository.findById("case-100")).thenReturn(Optional.of(created));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);
        ModerationCaseDetailResponse detail = service.decide(moderatorId, "case-100",
                new ModerationDecisionRequest(ModerationActionType.HIDE, "Policy violation", "Hidden"));

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        verify(messageService).hideMessage(messageId, moderatorId, "Policy violation");
    }
}
