package com.gamagerecruiters.marketplace.modules.review.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;

class ReviewContentCheckerTest {

    private final ReviewContentChecker checker = new ReviewContentChecker("scam, rip off");

    @Test
    @DisplayName("Clean or empty text has no flags (a negative review is not flagged)")
    void cleanText() {
        assertTrue(checker.check(null).isEmpty());
        assertTrue(checker.check("   ").isEmpty());
        assertTrue(checker.check("Terrible service, arrived 2 hours late and left the kitchen dirty. 1/5.").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Call me on 0771234567",
            "Phone +94 77 123 4567 for cheaper rates",
            "contact 077-123-4567",
            "Email me at kamal.services@gmail.com"
    })
    @DisplayName("Phone numbers and e-mail addresses -> CONTACT_DETAILS")
    void contactDetails(String text) {
        assertEquals(List.of(ModerationFlag.CONTACT_DETAILS), checker.check(text));
    }

    @Test
    @DisplayName("Short numbers (prices, times, room counts) are not phone numbers")
    void shortNumbersAreFine() {
        assertTrue(checker.check("Paid LKR 6,500 for 3 rooms, finished by 12:30 on 18/11/2026").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Book at https://cheap-clean.lk", "See www.example.com", "Visit cleanpro.com today"})
    @DisplayName("Links and domain names -> LINK")
    void links(String text) {
        assertEquals(List.of(ModerationFlag.LINK), checker.check(text));
    }

    @Test
    @DisplayName("Default and configured blocked words, whole words only, any case -> BLOCKED_WORDS")
    void blockedWords() {
        assertEquals(List.of(ModerationFlag.BLOCKED_WORDS), checker.check("Message me on WhatsApp"));
        assertEquals(List.of(ModerationFlag.BLOCKED_WORDS), checker.check("This was a total SCAM"));
        assertEquals(List.of(ModerationFlag.BLOCKED_WORDS), checker.check("What a rip off"));
        assertTrue(checker.check("The scampi was not part of the service").isEmpty());
    }

    @Test
    @DisplayName("Several problems -> all flags, in a fixed order; an e-mail is not also counted as a link")
    void severalFlags() {
        assertEquals(List.of(ModerationFlag.CONTACT_DETAILS, ModerationFlag.BLOCKED_WORDS),
                checker.check("scam! write to a@b.com"));
        assertEquals(List.of(ModerationFlag.CONTACT_DETAILS, ModerationFlag.LINK),
                checker.check("0771234567 or www.cleanpro.lk"));
    }

    // ------------------------------------------------------------------ AI-004 hook (WP09 ReviewModerationScorer)

    private static final ReviewAiResult HOLD = new ReviewAiResult(new ReviewAiScore(0.78, "FRAUD"), true);
    private static final ReviewAiResult NO_HOLD = new ReviewAiResult(new ReviewAiScore(0.10, "CLEAN"), false);

    @Test
    @DisplayName("AI-004 hold -> AI_SCORE is added after the rule-based flags; the score is returned with them")
    void scorerHoldsReview() {
        ReviewModerationScorer scorer = mock(ReviewModerationScorer.class);
        when(scorer.assess(anyString())).thenReturn(HOLD);
        ReviewContentChecker withScorer = new ReviewContentChecker("", scorer);

        ReviewContentAssessment assessment = withScorer.assess("Polite but suspicious text");
        assertEquals(List.of(ModerationFlag.AI_SCORE), assessment.flags());
        assertEquals(new ReviewAiScore(0.78, "FRAUD"), assessment.aiScore());
        assertEquals(List.of(ModerationFlag.CONTACT_DETAILS, ModerationFlag.AI_SCORE),
                withScorer.check("Call me on 0771234567"));
    }

    @Test
    @DisplayName("TL F1: one review operation asks the scorer exactly once (hold and score come from the same call)")
    void scoresOncePerOperation() {
        ReviewModerationScorer scorer = mock(ReviewModerationScorer.class);
        when(scorer.assess("Total scam")).thenReturn(HOLD);
        ReviewContentChecker withScorer = new ReviewContentChecker("", scorer);

        ReviewContentAssessment assessment = withScorer.assess("Total scam");

        assertEquals(List.of(ModerationFlag.AI_SCORE), assessment.flags());
        assertEquals(0.78, assessment.aiScore().score());
        verify(scorer, times(1)).assess("Total scam");
    }

    @Test
    @DisplayName("TL F1: separate operations with identical text get independent assessments (nothing is reused)")
    void identicalTextIsScoredAgain() {
        ReviewModerationScorer scorer = mock(ReviewModerationScorer.class);
        when(scorer.assess("Same text")).thenReturn(NO_HOLD, HOLD);
        ReviewContentChecker withScorer = new ReviewContentChecker("", scorer);

        ReviewContentAssessment first = withScorer.assess("Same text");
        ReviewContentAssessment second = withScorer.assess("Same text");

        assertTrue(first.flags().isEmpty());
        assertEquals(List.of(ModerationFlag.AI_SCORE), second.flags());
        assertEquals(new ReviewAiScore(0.78, "FRAUD"), second.aiScore());
        verify(scorer, times(2)).assess("Same text");
    }

    @Test
    @DisplayName("AI-004 says no -> only the rule-based result; blank text is never sent to the scorer")
    void scorerDoesNotHold() {
        ReviewModerationScorer scorer = mock(ReviewModerationScorer.class);
        when(scorer.assess(anyString())).thenReturn(NO_HOLD);
        ReviewContentChecker withScorer = new ReviewContentChecker("", scorer);

        assertTrue(withScorer.check("Great job, very careful.").isEmpty());
        assertTrue(withScorer.check("   ").isEmpty());
        assertNull(withScorer.assess("   ").aiScore());
        verify(scorer, never()).assess("   ");
    }

    @Test
    @DisplayName("TL F1: a failing scorer falls back to the rule-based result, and the next operation is scored again")
    void failingScorerFallsBackAndRecovers() {
        ReviewModerationScorer scorer = mock(ReviewModerationScorer.class);
        when(scorer.assess("See www.example.com"))
                .thenThrow(new IllegalStateException("AI service down"))
                .thenReturn(HOLD);
        ReviewContentChecker withScorer = new ReviewContentChecker("", scorer);

        ReviewContentAssessment duringOutage = withScorer.assess("See www.example.com");
        assertEquals(List.of(ModerationFlag.LINK), duringOutage.flags());
        assertNull(duringOutage.aiScore());

        ReviewContentAssessment afterRecovery = withScorer.assess("See www.example.com");
        assertEquals(List.of(ModerationFlag.LINK, ModerationFlag.AI_SCORE), afterRecovery.flags());
        assertEquals(new ReviewAiScore(0.78, "FRAUD"), afterRecovery.aiScore());
    }

    @Test
    @DisplayName("Without a scorer the checks are rule-based only (no AI_SCORE, no score)")
    void noScorer() {
        ReviewContentChecker rulesOnly = new ReviewContentChecker("", (ReviewModerationScorer) null);
        ReviewContentAssessment assessment = rulesOnly.assess("Polite but suspicious text");
        assertTrue(assessment.flags().isEmpty());
        assertNull(assessment.aiScore());
    }
}
