package com.gamagerecruiters.marketplace.modules.moderation.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

class AiModerationScorerTest {

    private final AiModerationPort port = mock(AiModerationPort.class);
    private final AiInteractionLogRepository logRepository = mock(AiInteractionLogRepository.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final PiiRedactor redactor = new PiiRedactor();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);

    private AiModerationScorer scorer(boolean enabled) {
        return new AiModerationScorer(port, redactor, logRepository, settings, enabled, 0.60, 0.85, clock);
    }

    @Test
    void featureFlagOffReturnsNoScoreButStillLogsAndDoesNotCallPort() {
        AiAssessment assessment = scorer(false).score("call me 0771234567", ContentType.MESSAGE);

        assertThat(assessment.scored()).isFalse();
        assertThat(assessment.score()).isNull();
        verify(port, never()).scoreContent(any(), any());
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        assertThat(captor.getValue().getOutcome()).isEqualTo(AiInteractionLog.Outcome.DISABLED);
        assertThat(captor.getValue().isFallbackUsed()).isTrue();
    }

    @Test
    void redactsPiiBeforeHandingTextToThePort() {
        when(port.scoreContent(any(), any()))
                .thenReturn(new ModerationScore(0.9, "CONTACT_SHARING", true, List.of("PHONE")));

        scorer(true).score("call me on 0771234567", ContentType.MESSAGE);

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(port).scoreContent(text.capture(), eq(ContentType.MESSAGE));
        assertThat(text.getValue()).doesNotContain("0771234567").contains("[phone]");
    }

    @Test
    void successAttachesScoreSignalsAndLogsSuccess() {
        when(port.scoreContent(any(), any()))
                .thenReturn(new ModerationScore(0.9, "CONTACT_SHARING", true, List.of("PHONE")));

        AiAssessment assessment = scorer(true).score("0771234567", ContentType.MESSAGE);

        assertThat(assessment.scored()).isTrue();
        assertThat(assessment.score()).isEqualTo(0.9);
        assertThat(assessment.signals().intentLabel()).isEqualTo("CONTACT_SHARING");
        assertThat(assessment.signals().regexMatched()).isTrue();
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        assertThat(captor.getValue().getOutcome()).isEqualTo(AiInteractionLog.Outcome.SUCCESS);
    }

    @Test
    void invalidOutputFallsBackToNoScore() {
        when(port.scoreContent(any(), any()))
                .thenReturn(new ModerationScore(5.0, "", false, List.of())); // out of range + blank category

        AiAssessment assessment = scorer(true).score("hello", ContentType.MESSAGE);

        assertThat(assessment.scored()).isFalse();
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        assertThat(captor.getValue().getOutcome()).isEqualTo(AiInteractionLog.Outcome.INVALID_OUTPUT);
    }

    @Test
    void scorerFailureNeverThrowsAndLogsError() {
        when(port.scoreContent(any(), any())).thenThrow(new RuntimeException("boom"));

        AiAssessment assessment = scorer(true).score("hello", ContentType.MESSAGE);

        assertThat(assessment.scored()).isFalse();
        ArgumentCaptor<AiInteractionLog> captor = ArgumentCaptor.forClass(AiInteractionLog.class);
        verify(logRepository).insert(captor.capture());
        assertThat(captor.getValue().getOutcome()).isEqualTo(AiInteractionLog.Outcome.ERROR);
    }

    @Test
    void thresholdsComeFromPlatformSettings() {
        when(settings.getDouble(eq("ai_flag_threshold"), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(0.5);
        when(settings.getDouble(eq("ai_high_risk_threshold"), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(0.9);

        ModerationThresholds thresholds = scorer(true).thresholds();

        assertThat(thresholds.flag()).isEqualTo(0.5);
        assertThat(thresholds.highRisk()).isEqualTo(0.9);
    }
}
