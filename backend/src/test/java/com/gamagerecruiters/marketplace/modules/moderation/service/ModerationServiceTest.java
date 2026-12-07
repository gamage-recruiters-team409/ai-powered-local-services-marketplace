package com.gamagerecruiters.marketplace.modules.moderation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiAssessment;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiModerationScorer;
import com.gamagerecruiters.marketplace.modules.moderation.ai.ModerationThresholds;
import com.gamagerecruiters.marketplace.modules.moderation.domain.AiSignals;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationActionType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ContentExcerpt;
import com.gamagerecruiters.marketplace.modules.moderation.dto.CreateReportRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ReportAcknowledgementResponse;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationGateway;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationUnavailableException;
import com.gamagerecruiters.marketplace.modules.moderation.repository.ModerationCaseRepository;

class ModerationServiceTest {

    private final ModerationCaseRepository repository = mock(ModerationCaseRepository.class);
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final ContentModerationGateway gateway = mock(ContentModerationGateway.class);
    private final AiModerationScorer scorer = mock(AiModerationScorer.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    private final ModerationService service =
            new ModerationService(repository, mongoTemplate, gateway, scorer, clock);

    private ModerationCase pendingCase() {
        return ModerationCase.open(ContentType.MESSAGE, "msg-1", "author-1", "reporter-1",
                com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource.USER_REPORT,
                "SPAM", "note", clock.instant());
    }

    // ------------------------------------------------------------------ report (F1 eligibility + F2 response)

    @Test
    void reportValidatesEligibilityThenAcknowledgesWithoutInternalFields() {
        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(gateway.fetchExcerptForReport(ContentType.MESSAGE, "msg-1"))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "call me 0771234567", "author-1", "VISIBLE"));
        when(scorer.score(anyString(), eq(ContentType.MESSAGE)))
                .thenReturn(AiAssessment.of(0.9, new AiSignals("CONTACT_SHARING", 0.9, true, List.of("PHONE"))));
        when(repository.insert((ModerationCase) any())).thenAnswer(inv -> inv.getArgument(0));

        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-1", "SPAM", "note");
        ReportAcknowledgementResponse ack = service.report("reporter-1", request);

        // F1/F6-R1: authorize first, create the case, and flag the owning content only AFTER the case is stored.
        InOrder order = inOrder(gateway, repository);
        order.verify(gateway).validateReportEligibility(ContentType.MESSAGE, "msg-1", "reporter-1");
        order.verify(repository).insert((ModerationCase) any());
        order.verify(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");

        // F2: the reporter sees only reportId + status + createdAt (no AI signals / target / excerpt / history).
        assertThat(ack.status()).isEqualTo(CaseStatus.PENDING);
        assertThat(ack.createdAt()).isEqualTo(clock.instant());
    }

    @Test
    void reportRejectedWhenNotEligibleCreatesNoCase() {
        doThrow(new AccessDeniedException("not a participant"))
                .when(gateway).validateReportEligibility(ContentType.MESSAGE, "msg-1", "reporter-1");

        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-1", "SPAM", "note");
        assertThatThrownBy(() -> service.report("reporter-1", request))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).insert((ModerationCase) any());
        verify(gateway, never()).flagReportedContent(any(), any());
    }

    @Test
    void reportRollsBackTheCaseWhenFlaggingTheOwningContentFails() {
        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(gateway.fetchExcerptForReport(any(), any())).thenReturn(ContentExcerpt.unavailable("MESSAGE"));
        when(repository.insert((ModerationCase) any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("flag write failed"))
                .when(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");

        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-1", "SPAM", null);
        assertThatThrownBy(() -> service.report("reporter-1", request))
                .isInstanceOf(ContentModerationUnavailableException.class);

        // F6-R1: the just-created case is rolled back so a flagged message never exists without a case (and vice versa).
        verify(repository, never()).deleteById(any());
        verify(mongoTemplate).remove(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class));
    }

    @Test
    void reportIsDeduplicatedPerContentAndReporter() {
        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                ContentType.MESSAGE, "msg-1", "reporter-1", CaseStatus.PENDING))
                .thenReturn(Optional.of(pendingCase()));

        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-1", "SPAM", null);
        assertThatThrownBy(() -> service.report("reporter-1", request))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("already have an open report");
        verify(repository, never()).insert((ModerationCase) any());
    }

    // ------------------------------------------------------------------ decide (F3 concurrency-safe)

    @Test
    void hideClaimsBeforeMutatingOwningModuleThenMarksHidden() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "HIDDEN"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down");
        ModerationCaseDetailResponse detail = service.decide("mod-1", "case-1", req);

        // F3: the version-guarded claim (save) must happen BEFORE the owning-module take-down.
        InOrder order = inOrder(repository, gateway);
        order.verify(repository).save(any(ModerationCase.class));
        order.verify(gateway).hide(ContentType.MESSAGE, "msg-1", "mod-1", "SPAM", "Taken down");

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(c.getStatus()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(c.getPendingAction()).isNull();
    }

    @Test
    void hideFailureReleasesClaimAndLeavesCasePending() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new ContentModerationUnavailableException("owning module down"))
                .when(gateway).hide(any(), any(), any(), any(), any());

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, null, "Taken down");
        assertThatThrownBy(() -> service.decide("mod-1", "case-1", req))
                .isInstanceOf(ContentModerationUnavailableException.class);

        // F3-R3: Ambiguous HIDE failure preserves the HIDE claim for reconciliation, never HIDDEN or freely REJECTed.
        assertThat(c.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(c.getPendingAction()).isEqualTo(ModerationActionType.HIDE);
        assertThat(c.isOwnerActionApplied()).isFalse();
    }

    @Test
    void concurrentDecisionThatLosesTheClaimConflictsBeforeMutating() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        // The claim save loses the optimistic race (another decision claimed the case first).
        when(repository.save(any(ModerationCase.class)))
                .thenThrow(new OptimisticLockingFailureException("claimed by another decision"));

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down");
        assertThatThrownBy(() -> service.decide("mod-1", "case-1", req))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("being decided");

        verify(gateway, never()).hide(any(), any(), any(), any(), any());
    }

    @Test
    void recoversAppliedHideWithoutReapplyingTheTakeDown() {
        // A prior HIDE applied the owning-module take-down but crashed before finalizing.
        ModerationCase c = pendingCase();
        c.claim(ModerationActionType.HIDE, "mod-1", "Taken down", clock.instant());
        c.markOwnerActionApplied();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "HIDDEN"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down");
        ModerationCaseDetailResponse detail = service.decide("mod-2", "case-1", req);

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        verify(gateway, never()).hide(any(), any(), any(), any(), any()); // idempotent — not re-applied
    }

    @Test
    void decisionInProgressByAnotherRequestConflicts() {
        ModerationCase c = pendingCase();
        c.claim(ModerationActionType.HIDE, "mod-1", "Taken down", clock.instant()); // claimed, not yet applied
        when(repository.findById("case-1")).thenReturn(Optional.of(c));

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.REJECT, null, "late");
        assertThatThrownBy(() -> service.decide("mod-2", "case-1", req))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("being decided");
    }

    @Test
    void recoversAbandonedHideByRedrivingTheTakeDownIdempotently() {
        // F3-R1: a HIDE claim that was interrupted before the take-down was durably recorded (ownerActionApplied=false)
        // and is now stale -> reconciled by re-driving the take-down under the ORIGINAL moderator, then finalized.
        ModerationCase c = pendingCase();
        c.claim(ModerationActionType.HIDE, "mod-1", "Taken down", Instant.parse("2026-12-01T09:00:00Z")); // stale
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "HIDDEN"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);

        // A fresh request (any action) that lands on the abandoned claim triggers recovery of the claimed HIDE.
        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.REJECT, null, "retry");
        ModerationCaseDetailResponse detail = service.decide("mod-2", "case-1", req);

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        verify(gateway, times(1)).hide(ContentType.MESSAGE, "msg-1", "mod-1", null, "Taken down"); // original actor+note
        assertThat(c.getStatus()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(c.getPendingAction()).isNull();
    }

    @Test
    void recoversAbandonedRejectByFinalizingWithoutOwningMutation() {
        ModerationCase c = pendingCase();
        c.claim(ModerationActionType.REJECT, "mod-1", "Not upheld", Instant.parse("2026-12-01T09:00:00Z")); // stale
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, null, "retry");
        ModerationCaseDetailResponse detail = service.decide("mod-2", "case-1", req);

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
        verify(gateway, never()).hide(any(), any(), any(), any(), any());
    }

    @Test
    void abandonedHideWhoseRecoveryFailsIsUnlockedBackToPending() {
        ModerationCase c = pendingCase();
        c.claim(ModerationActionType.HIDE, "mod-1", "Taken down", Instant.parse("2026-12-01T09:00:00Z")); // stale
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new ContentModerationUnavailableException("still down"))
                .when(gateway).hide(any(), any(), any(), any(), any());

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.HIDE, null, "retry");
        assertThatThrownBy(() -> service.decide("mod-2", "case-1", req))
                .isInstanceOf(ContentModerationUnavailableException.class);

        // F3-R2: Ambiguous HIDE is NOT released to freely decidable PENDING until reconciled.
        assertThat(c.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(c.getPendingAction()).isEqualTo(ModerationActionType.HIDE);
    }

    @Test
    void rejectMarksRejectedAndTriggersClearFlag() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Not upheld");
        ModerationCaseDetailResponse detail = service.decide("mod-1", "case-1", req);

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
        verify(gateway).onReject(ContentType.MESSAGE, "msg-1");
        verify(gateway, never()).hide(any(), any(), any(), any(), any());
    }

    @Test
    void decidingAnAlreadyDecidedCaseConflicts() {
        ModerationCase c = pendingCase();
        c.decide(CaseStatus.HIDDEN, "mod-0", clock.instant(), "already");
        when(repository.findById("case-1")).thenReturn(Optional.of(c));

        ModerationDecisionRequest req = new ModerationDecisionRequest(ModerationActionType.REJECT, null, "late");
        assertThatThrownBy(() -> service.decide("mod-1", "case-1", req))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("already been decided");
    }

    @Test
    void f6_rejectingOneReportWhileAnotherPendingRemainsDoesNotClearFlag() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.PENDING))
                .thenReturn(1L); // another reporter's case is still pending
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.HIDDEN))
                .thenReturn(0L);
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);

        ModerationCaseDetailResponse detail = service.decide("mod-1", "case-1",
                new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Not upheld"));

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
        verify(gateway, never()).onReject(any(), any());
    }

    @Test
    void f6_rejectingReportWhenHiddenDecisionExistsDoesNotClearFlag() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.PENDING))
                .thenReturn(0L);
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.HIDDEN))
                .thenReturn(1L); // previously hidden by another case
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "HIDDEN"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(1L);

        ModerationCaseDetailResponse detail = service.decide("mod-1", "case-1",
                new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Duplicate"));

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
        verify(gateway, never()).onReject(any(), any());
    }

    @Test
    void f3r2_concurrentRecoveryOfExpiredClaimOnlyOneExecutesHide() {
        ModerationCase expired = pendingCase();
        expired.claim(ModerationActionType.HIDE, "mod-orig", "SPAM", "Orig note",
                clock.instant().minus(java.time.Duration.ofMinutes(10)));
        when(repository.findById("case-1")).thenReturn(Optional.of(expired));
        // Concurrent recovery loses @Version race on claim(moderationCase)
        when(repository.save(any(ModerationCase.class)))
                .thenThrow(new org.springframework.dao.OptimisticLockingFailureException("stale version"));

        assertThatThrownBy(() -> service.decide("mod-2", "case-1",
                new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Retry")))
                .isInstanceOf(ResourceConflictException.class);
        verify(gateway, never()).hide(any(), any(), any(), any(), any());
    }

    @Test
    void f3r2_recoveryPreservesOriginalReasonAndDoesNotReleaseAmbiguousHideOnFailure() {
        ModerationCase expired = pendingCase();
        expired.claim(ModerationActionType.HIDE, "mod-orig", "SPAM", "Orig note",
                clock.instant().minus(java.time.Duration.ofMinutes(10)));
        when(repository.findById("case-1")).thenReturn(Optional.of(expired));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.doThrow(new IllegalStateException("WP06 timeout"))
                .when(gateway).hide(ContentType.MESSAGE, "msg-1", "mod-orig", "SPAM", "Orig note");

        assertThatThrownBy(() -> service.decide("mod-2", "case-1",
                new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Other")))
                .isInstanceOf(IllegalStateException.class);

        // Original reason was preserved and claim was NOT released back to freely decidable PENDING
        verify(gateway).hide(ContentType.MESSAGE, "msg-1", "mod-orig", "SPAM", "Orig note");
        assertThat(expired.getPendingAction()).isEqualTo(ModerationActionType.HIDE);
        assertThat(expired.getPendingReason()).isEqualTo("SPAM");
        assertThat(expired.getDecisionBy()).isEqualTo("mod-orig");
    }

    @Test
    void f3r2_slowOriginalOperationConflictsWithExpiredClaimTakeover() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        // Step 1 claim succeeds; Step 2 markOwnerActionApplied save fails due to recovery takeover
        when(repository.save(any(ModerationCase.class)))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new org.springframework.dao.OptimisticLockingFailureException("taken over by recovery"));

        assertThatThrownBy(() -> service.decide("mod-1", "case-1",
                new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Slow op")))
                .isInstanceOf(ResourceConflictException.class);
    }

    @Test
    void f6r2_concurrentReportDuringRejectReappliesFlag() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        // First count: 0 pending; post-clear count: 1 pending (concurrent report arrived)
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.PENDING))
                .thenReturn(0L)
                .thenReturn(1L);
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.HIDDEN))
                .thenReturn(0L);
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);

        service.decide("mod-1", "case-1", new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Not upheld"));

        verify(gateway).onReject(ContentType.MESSAGE, "msg-1");
        verify(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");
    }

    @Test
    void f6r2_flagFailureUsesConditionalDeleteInsteadOfUnconditionalDeleteById() {
        when(repository.findByContentTypeAndContentRefAndReporterIdAndStatus(
                ContentType.MESSAGE, "msg-1", "reporter-1", CaseStatus.PENDING)).thenReturn(Optional.empty());
        when(gateway.fetchExcerptForReport(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "hi", "author-1", "VISIBLE"));
        when(scorer.score(any(), any())).thenReturn(AiAssessment.notScored());
        when(repository.insert(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("WP06 down")).when(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");

        assertThatThrownBy(() -> service.report("reporter-1",
                new CreateReportRequest(ContentType.MESSAGE, "msg-1", "Spam", null)))
                .isInstanceOf(ContentModerationUnavailableException.class);

        verify(repository, never()).deleteById(any());
        verify(mongoTemplate).remove(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class));
    }

    @Test
    void f3r3_initialHideFailurePreservesHideClaimInsteadOfReleasingToPending() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("committed then timed out"))
                .when(gateway).hide(ContentType.MESSAGE, "msg-1", "mod-1", "SPAM", "Note");

        assertThatThrownBy(() -> service.decide("mod-1", "case-1",
                new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Note")))
                .isInstanceOf(IllegalStateException.class);

        // Claim must be preserved (not released) so a subsequent REJECT cannot overwrite an ambiguous HIDE
        assertThat(c.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(c.getPendingAction()).isEqualTo(ModerationActionType.HIDE);
        assertThat(c.getPendingReason()).isEqualTo("SPAM");
        assertThat(c.getDecisionBy()).isEqualTo("mod-1");
    }

    @Test
    void f6r3_newlyDetectedPendingReportRejectedBeforeReflagClearsFlagAgain() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.PENDING))
                .thenReturn(0L)
                .thenReturn(1L)
                .thenReturn(0L);
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.HIDDEN))
                .thenReturn(0L);
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);

        service.decide("mod-1", "case-1", new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Not upheld"));

        verify(gateway, org.mockito.Mockito.times(2)).onReject(ContentType.MESSAGE, "msg-1");
        verify(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");
    }

    @Test
    void f6r3_reflagFailureDoesNotPropagateAfterRejectIsPersisted() {
        ModerationCase c = pendingCase();
        when(repository.findById("case-1")).thenReturn(Optional.of(c));
        when(repository.save(any(ModerationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.PENDING))
                .thenReturn(0L)
                .thenReturn(1L);
        when(repository.countByContentTypeAndContentRefAndStatus(ContentType.MESSAGE, "msg-1", CaseStatus.HIDDEN))
                .thenReturn(0L);
        when(gateway.fetchExcerpt(any(), any()))
                .thenReturn(new ContentExcerpt(true, "MESSAGE", "x", "author-1", "VISIBLE"));
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.6, 0.85));
        when(repository.countByTargetIdAndStatus(any(), any())).thenReturn(0L);
        doThrow(new IllegalStateException("WP06 down")).when(gateway).flagReportedContent(ContentType.MESSAGE, "msg-1");

        ModerationCaseDetailResponse detail = service.decide("mod-1", "case-1",
                new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Not upheld"));

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
    }

    @Test
    void listFlaggedMessagesDelegatesToTheGatewayFacade() {
        var page = new com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse(
                List.of(), 1, 20, 42, 3);
        when(gateway.listFlaggedMessages(
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.AI,
                com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus.HIDDEN, 1, 20))
                .thenReturn(page);

        var result = service.listFlaggedMessages(
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.AI,
                com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus.HIDDEN, 1, 20);

        assertThat(result).isSameAs(page);
        verify(gateway).listFlaggedMessages(
                com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource.AI,
                com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus.HIDDEN, 1, 20);
    }

    // ------------------------------------------------------------------ per-status insights (Reported-content tabs)

    @Test
    void insightsAggregatesPerStatusByReasonAndTrendFromRealCases() {
        // total for the HIDDEN tab
        when(mongoTemplate.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(4L);

        // Two aggregate() calls in order: first perDay (by decisionAt), then byReason.
        var perDay = new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                List.of(new org.bson.Document("_id", "2026-12-01").append("count", 2)), new org.bson.Document());
        var byReason = new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                List.of(new org.bson.Document("_id", "HARASSMENT").append("count", 3),
                        new org.bson.Document("_id", "SPAM").append("count", 1)), new org.bson.Document());
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                eq(ModerationCase.COLLECTION), eq(org.bson.Document.class)))
                .thenReturn(perDay).thenReturn(byReason);

        var insights = service.insights(CaseStatus.HIDDEN, null, null, null);

        assertThat(insights.status()).isEqualTo("HIDDEN");
        assertThat(insights.total()).isEqualTo(4L);
        // by-reason is real and most-cited first
        assertThat(insights.byReason()).hasSize(2);
        assertThat(insights.byReason().get(0).reason()).isEqualTo("HARASSMENT");
        assertThat(insights.byReason().get(0).count()).isEqualTo(3L);
        // 14-day window is zero-filled, with the one real day carrying its count
        assertThat(insights.perDay()).hasSize(14);
        assertThat(insights.perDay()).anySatisfy(d -> {
            assertThat(d.day().toString()).isEqualTo("2026-12-01");
            assertThat(d.count()).isEqualTo(2L);
        });
        assertThat(insights.perDay().stream().mapToLong(
                com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDashboardResponse.DayCount::count)
                .sum()).isEqualTo(2L);
    }

    @Test
    void insightsOnAnEmptyTabReturnsZeroTotalEmptyReasonsAndZeroFilledTrend() {
        when(mongoTemplate.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(0L);
        var empty = new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                List.<org.bson.Document>of(), new org.bson.Document());
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                eq(ModerationCase.COLLECTION), eq(org.bson.Document.class)))
                .thenReturn(empty);

        var insights = service.insights(CaseStatus.REJECTED, null, null, null);

        assertThat(insights.total()).isZero();
        assertThat(insights.byReason()).isEmpty();
        assertThat(insights.perDay()).hasSize(14);
        assertThat(insights.perDay()).allSatisfy(d -> assertThat(d.count()).isZero());
    }

    @Test
    void dashboardMarksFlaggedMessagesUnavailableOnGatewayFailure() {
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        when(mongoTemplate.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(0L);
        var emptyAgg = new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                List.<org.bson.Document>of(), new org.bson.Document());
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                eq(ModerationCase.COLLECTION), eq(org.bson.Document.class)))
                .thenReturn(emptyAgg);
        when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(List.of());
        when(gateway.countFlaggedMessages()).thenThrow(new RuntimeException("WP06 timeout"));

        var dashboard = service.dashboard();

        assertThat(dashboard.flaggedMessages()).isZero();
        assertThat(dashboard.flaggedMessagesAvailable()).isFalse();
    }

    @Test
    void dashboardDistinguishesGenuineZeroFlaggedMessages() {
        when(scorer.thresholds()).thenReturn(new ModerationThresholds(0.60, 0.85));
        when(mongoTemplate.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(0L);
        var emptyAgg = new org.springframework.data.mongodb.core.aggregation.AggregationResults<>(
                List.<org.bson.Document>of(), new org.bson.Document());
        when(mongoTemplate.aggregate(any(org.springframework.data.mongodb.core.aggregation.Aggregation.class),
                eq(ModerationCase.COLLECTION), eq(org.bson.Document.class)))
                .thenReturn(emptyAgg);
        when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class), eq(ModerationCase.class)))
                .thenReturn(List.of());
        when(gateway.countFlaggedMessages()).thenReturn(0L);

        var dashboard = service.dashboard();

        assertThat(dashboard.flaggedMessages()).isZero();
        assertThat(dashboard.flaggedMessagesAvailable()).isTrue();
    }
}
