package com.gamagerecruiters.marketplace.modules.review.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    @DisplayName("Scores a review with the WP09 AI-004 scorer; holds at or above the flag threshold")
    void scoresAndHolds() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score("Total scam, send money first", ContentType.REVIEW)).thenReturn(assessed(0.75, "FRAUD"));
        when(ai.score("Great job", ContentType.REVIEW)).thenReturn(assessed(0.0, "CLEAN"));
        when(ai.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertEquals(new ReviewAiResult(new ReviewAiScore(0.75, "FRAUD"), true), scorer.assess("Total scam, send money first"));
        verify(ai, times(1)).score("Total scam, send money first", ContentType.REVIEW);
        assertEquals(new ReviewAiResult(new ReviewAiScore(0.0, "CLEAN"), false), scorer.assess("Great job"));
    }

    @Test
    @DisplayName("TL F1: no cache between operations – identical text runs the current WP09 pipeline every time")
    void identicalTextIsScoredEveryTime() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score("Same text", ContentType.REVIEW)).thenReturn(assessed(0.10, "CLEAN"), assessed(0.90, "FRAUD"));
        when(ai.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertFalse(scorer.assess("Same text").hold());
        ReviewAiResult second = scorer.assess("Same text");
        assertTrue(second.hold());
        assertEquals(new ReviewAiScore(0.90, "FRAUD"), second.score());
        verify(ai, times(2)).score("Same text", ContentType.REVIEW);
    }

    @Test
    @DisplayName("TL F1: an earlier unavailable result does not block a later successful assessment of the same text")
    void unavailableThenScored() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score("Same text", ContentType.REVIEW)).thenReturn(AiAssessment.notScored(), assessed(0.70, "SPAM"));
        when(ai.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertEquals(ReviewAiResult.none(), scorer.assess("Same text"));
        assertEquals(new ReviewAiResult(new ReviewAiScore(0.70, "SPAM"), true), scorer.assess("Same text"));
    }

    @Test
    @DisplayName("Not scored (disabled or failed), blank text or no WP09 scorer: no score and no hold")
    void noScore() {
        AiModerationScorer ai = mock(AiModerationScorer.class);
        when(ai.score(anyString(), eq(ContentType.REVIEW))).thenReturn(AiAssessment.notScored());
        AiReviewModerationScorer scorer = scorerWith(ai);

        assertEquals(ReviewAiResult.none(), scorer.assess("Anything"));
        assertEquals(ReviewAiResult.none(), scorer.assess("   "));
        verify(ai, never()).score("   ", ContentType.REVIEW);

        assertEquals(ReviewAiResult.none(), scorerWith(null).assess("Anything"));
    }
}
