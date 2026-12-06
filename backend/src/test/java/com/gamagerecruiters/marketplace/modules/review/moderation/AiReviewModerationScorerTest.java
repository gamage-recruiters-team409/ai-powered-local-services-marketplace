package com.gamagerecruiters.marketplace.modules.review.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.gamagerecruiters.marketplace.modules.moderation.ai.AiAssessment;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiModerationScorer;
import com.gamagerecruiters.marketplace.modules.moderation.ai.ModerationThresholds;
import com.gamagerecruiters.marketplace.modules.moderation.domain.AiSignals;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;

class AiReviewModerationScorerTest {

    @SuppressWarnings("unchecked")
    private static AiReviewModerationScorer scorerWith(AiModerationScorer ai) {
        ObjectProvider<AiModerationScorer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(ai);
        return new AiReviewModerationScorer(provider);
    }

    private static AiAssessment assessed(double score, String category) {
        return AiAssessment.of(score, new AiSignals(category, score, false, List.of()));
    }

    @Test
    @DisplayName("Scores a review with the WP09 AI-004 scorer; holds at or above the flag threshold; scored once per text")
    void scoresAndHolds() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score("Total scam, send money first", ContentType.REVIEW)).thenReturn(assessed(0.75, "FRAUD"));
        when(ai.score("Great job", ContentType.REVIEW)).thenReturn(assessed(0.0, "CLEAN"));
        when(ai.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertTrue(scorer.shouldHold("Total scam, send money first"));
        assertEquals(new ReviewAiScore(0.75, "FRAUD"), scorer.score("Total scam, send money first"));
        verify(ai, times(1)).score("Total scam, send money first", ContentType.REVIEW);

        assertFalse(scorer.shouldHold("Great job"));
        assertEquals(new ReviewAiScore(0.0, "CLEAN"), scorer.score("Great job"));
    }

    @Test
    @DisplayName("Not scored (disabled or failed), blank text or no WP09 scorer: no score and no hold")
    void noScore() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score(anyString(), eq(ContentType.REVIEW))).thenReturn(AiAssessment.notScored());
        when(ai.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertNull(scorer.score("Anything"));
        assertFalse(scorer.shouldHold("Anything"));
        assertNull(scorer.score("   "));
        verify(ai, never()).score("   ", ContentType.REVIEW);

        AiReviewModerationScorer withoutWp09 = scorerWith(null);
        assertNull(withoutWp09.score("Anything"));
        assertFalse(withoutWp09.shouldHold("Anything"));
    }
}
