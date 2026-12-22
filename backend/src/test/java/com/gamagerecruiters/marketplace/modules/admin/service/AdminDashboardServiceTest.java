package com.gamagerecruiters.marketplace.modules.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mockito;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeAppeal;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeCategory;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeDecision;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.operations.dto.DayCount;
import com.gamagerecruiters.marketplace.modules.operations.dto.OperationsDashboard;
import com.gamagerecruiters.marketplace.modules.operations.dto.OpsSection;
import com.gamagerecruiters.marketplace.modules.operations.service.OperationsDashboardService;

class AdminDashboardServiceTest {

    private MongoTemplate mongoTemplate;
    private OperationsDashboardService operationsDashboardService;
    private UserDirectoryPort userDirectory;
    private Clock fixedClock;
    private AdminDashboardService service;

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    @BeforeEach
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);
        operationsDashboardService = mock(OperationsDashboardService.class);
        userDirectory = mock(UserDirectoryPort.class);
        fixedClock = Clock.fixed(NOW, COLOMBO_ZONE);

        service = new AdminDashboardService(
                mongoTemplate,
                Optional.of(operationsDashboardService),
                Optional.of(userDirectory),
                fixedClock
        );
    }

    @Test
    @DisplayName("Aggregates real open disputes, appeals, overdue operations, and marks external metrics unavailable")
    void aggregatesDashboardData() {
        Dispute d1 = new Dispute();
        d1.setId("dsp-1");
        d1.setStatus(DisputeStatus.UNDER_REVIEW);
        d1.setCategory(DisputeCategory.NO_SHOW);
        d1.setCreatedAt(NOW.minus(Duration.ofHours(5)));
        d1.setCustomerId("cust-1");
        d1.setProviderId("prov-1");

        Dispute d2 = new Dispute();
        d2.setId("dsp-2");
        d2.setStatus(DisputeStatus.APPEALED);
        d2.setCategory(DisputeCategory.POOR_QUALITY);
        d2.setCreatedAt(NOW.minus(Duration.ofHours(18)));
        d2.setCustomerId("cust-2");
        d2.setProviderId("prov-2");
        DisputeAppeal appeal = new DisputeAppeal();
        appeal.setFiledAt(NOW.minus(Duration.ofHours(18)));
        d2.setAppeal(appeal);

        Dispute d3 = new Dispute();
        d3.setId("dsp-3");
        d3.setStatus(DisputeStatus.RESOLVED_FINAL);
        d3.setCategory(DisputeCategory.PRICING_OR_PAYMENT);
        d3.setCreatedAt(NOW.minus(Duration.ofDays(2)));
        d3.setFinalizedAt(NOW.minus(Duration.ofDays(1)));

        // Mock find calls:
        // 1. openDisputesList (UNDER_REVIEW, APPEALED, AWAITING_RESPONSE)
        // 2. raisedInRange (velocity - createdAt >= rangeStart)
        // 3. resolvedCandidates (velocity - finalizedAt/decidedAt in range)
        // 4. disputesByReason (createdAt >= rangeStart)
        // 5. recentDisputes (top 5 by createdAt DESC)
        when(mongoTemplate.find(any(Query.class), eq(Dispute.class)))
                .thenReturn(List.of(d1, d2))    // openDisputesList
                .thenReturn(List.of(d1, d2, d3)) // raisedInRange
                .thenReturn(List.of(d3))          // resolvedCandidates (only d3 has finalizedAt in range)
                .thenReturn(List.of(d1, d2, d3)) // disputesByReason
                .thenReturn(List.of(d1, d2));    // recentDisputes

        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(1L);

        when(userDirectory.findDisplayName("cust-1")).thenReturn(Optional.of("Sarah Jenkins"));
        when(userDirectory.findDisplayName("prov-1")).thenReturn(Optional.of("CleanPro Ltd"));

        OperationsDashboard.Response opsRes = new OperationsDashboard.Response(
                OpsSection.of(7L),
                OpsSection.of(5L),
                OpsSection.of(4L),
                OpsSection.unavailable("not used"),
                OpsSection.unavailable("not used"),
                OpsSection.unavailable("not used")
        );
        when(operationsDashboardService.dashboard()).thenReturn(opsRes);

        AdminDashboardResponse res = service.getDashboard("30d");

        assertThat(res).isNotNull();

        // 1. Open disputes
        assertThat(res.openDisputes().available()).isTrue();
        assertThat(res.openDisputes().value()).isEqualTo(2L);
        assertThat(res.openDisputes().metadata().get("highPriorityCount")).isEqualTo(1L);
        assertThat(res.openDisputes().metadata().get("deltaToday")).isEqualTo(1L);

        // 2. Appeals waiting
        assertThat(res.appealsWaiting().available()).isTrue();
        assertThat(res.appealsWaiting().value()).isEqualTo(1L);
        assertThat(res.appealsWaiting().metadata().get("urgent")).isEqualTo(true);

        // 3. Reported content
        assertThat(res.reportedContent().available()).isTrue();
        assertThat(res.reportedContent().value()).isEqualTo(0L);
        assertThat(res.reportedContent().source()).isEqualTo("ModerationCase / WP06 Messaging");

        // 4. Overdue bookings
        assertThat(res.overdueBookings().available()).isTrue();
        assertThat(res.overdueBookings().value()).isEqualTo(7L);
        assertThat(res.overdueBookings().source()).isEqualTo("OperationsDashboardService");

        // 5. Velocity — d3 resolved with 24h duration, d2 APPEALED excluded
        assertThat(res.disputesRaisedVsResolved().available()).isTrue();
        assertThat(res.disputesRaisedVsResolved().avgResolutionHours()).isEqualTo(24.0);

        // 6. Reasons breakdown
        assertThat(res.disputesByReason().available()).isTrue();
        assertThat(res.disputesByReason().totalCases()).isEqualTo(3L);
        assertThat(res.disputesByReason().distribution()).hasSize(4);

        // 7. Recent disputes - F8: authoritative disputeId and clean display caseId
        assertThat(res.recentDisputes()).hasSize(2);
        assertThat(res.recentDisputes().get(0).disputeId()).isEqualTo("dsp-1");
        assertThat(res.recentDisputes().get(0).caseId()).doesNotStartWith("#");
        assertThat(res.recentDisputes().get(0).customerName()).isEqualTo("Sarah Jenkins");
        assertThat(res.recentDisputes().get(0).providerName()).isEqualTo("CleanPro Ltd");

        // 8. Needs attention - F8: aligned with registered operational routes
        assertThat(res.needsAttention().overdueBookings().count()).isEqualTo(7L);
        assertThat(res.needsAttention().overdueBookings().targetPath()).isEqualTo("/admin/admin/overdue-bookings");
        assertThat(res.needsAttention().lateCases().count()).isEqualTo(5L);
        assertThat(res.needsAttention().lateCases().targetPath()).isEqualTo("/admin/admin/late-cases");
        assertThat(res.needsAttention().repeatCancellations().count()).isEqualTo(4L);
        assertThat(res.needsAttention().repeatCancellations().targetPath()).isEqualTo("/admin/admin/repeat-cancellations");
        assertThat(res.needsAttention().appealsWaiting().targetPath()).isEqualTo("/admin/admin/disputes?status=APPEALED");

        // F5: Dispatch status is UNKNOWN (not hardcoded ONLINE)
        assertThat(res.needsAttention().automatedDispatch().status()).isEqualTo("UNKNOWN");
        assertThat(res.needsAttention().automatedDispatch().healthy()).isFalse();
    }

    @Test
    @DisplayName("F4: Dispute created before range but resolved inside it contributes to resolved count")
    void disputeCreatedBeforeRangeResolvedInsideRange() {
        // Dispute created 60 days ago (before the 30d range) but finalized 2 days ago (inside range)
        Dispute oldDispute = new Dispute();
        oldDispute.setId("dsp-old");
        oldDispute.setStatus(DisputeStatus.RESOLVED_FINAL);
        oldDispute.setCategory(DisputeCategory.NO_SHOW);
        oldDispute.setCreatedAt(NOW.minus(Duration.ofDays(60)));
        oldDispute.setFinalizedAt(NOW.minus(Duration.ofDays(2)));
        oldDispute.setCustomerId("cust-1");
        oldDispute.setProviderId("prov-1");

        // Dispute created inside range
        Dispute newDispute = new Dispute();
        newDispute.setId("dsp-new");
        newDispute.setStatus(DisputeStatus.UNDER_REVIEW);
        newDispute.setCategory(DisputeCategory.POOR_QUALITY);
        newDispute.setCreatedAt(NOW.minus(Duration.ofDays(5)));
        newDispute.setCustomerId("cust-2");
        newDispute.setProviderId("prov-2");

        when(mongoTemplate.find(any(Query.class), eq(Dispute.class)))
                .thenReturn(List.of())            // openDisputesList (empty for simplicity)
                .thenReturn(List.of(newDispute))   // raisedInRange (only newDispute has createdAt in range)
                .thenReturn(List.of(oldDispute))   // resolvedCandidates (oldDispute has finalizedAt in range)
                .thenReturn(List.of(newDispute))   // disputesByReason
                .thenReturn(List.of());            // recentDisputes
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        stubOpsUnavailable();

        AdminDashboardResponse res = service.getDashboard("30d");

        // totalRaised = 1 (newDispute), totalResolved = 1 (oldDispute resolved in range)
        assertThat(res.disputesRaisedVsResolved().resolutionVelocityPct()).isEqualTo(100.0);
        // Resolution time for oldDispute: 60 days - 2 days = 58 days = 1392 hours
        assertThat(res.disputesRaisedVsResolved().avgResolutionHours()).isGreaterThan(0);
    }

    @Test
    @DisplayName("F4: Dispute under appeal is NOT counted as resolved")
    void disputeUnderAppealNotResolvedYet() {
        // Dispute with initial decision but still under appeal
        Dispute appealedDispute = new Dispute();
        appealedDispute.setId("dsp-appealed");
        appealedDispute.setStatus(DisputeStatus.APPEALED);
        appealedDispute.setCategory(DisputeCategory.NO_SHOW);
        appealedDispute.setCreatedAt(NOW.minus(Duration.ofDays(10)));
        DisputeDecision initialDecision = new DisputeDecision();
        initialDecision.setDecidedAt(NOW.minus(Duration.ofDays(5)));
        appealedDispute.setDecision(initialDecision);
        DisputeAppeal disputeAppeal = new DisputeAppeal();
        disputeAppeal.setFiledAt(NOW.minus(Duration.ofDays(4)));
        appealedDispute.setAppeal(disputeAppeal);

        when(mongoTemplate.find(any(Query.class), eq(Dispute.class)))
                .thenReturn(List.of(appealedDispute)) // openDisputesList
                .thenReturn(List.of(appealedDispute))  // raisedInRange
                .thenReturn(List.of(appealedDispute))  // resolvedCandidates (has decision.decidedAt in range)
                .thenReturn(List.of(appealedDispute))  // disputesByReason
                .thenReturn(List.of(appealedDispute)); // recentDisputes
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        stubOpsUnavailable();

        AdminDashboardResponse res = service.getDashboard("30d");

        // Despite having an initial decision, the dispute is APPEALED so resolved = 0
        assertThat(res.disputesRaisedVsResolved().resolutionVelocityPct()).isEqualTo(0.0);
        assertThat(res.disputesRaisedVsResolved().avgResolutionHours()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("F5: Independent availability flags per ops metric source")
    void independentOpsAvailabilityFlags() {
        when(mongoTemplate.find(any(Query.class), eq(Dispute.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        // Overdue available, late UNavailable, repeat available
        OperationsDashboard.Response opsRes = new OperationsDashboard.Response(
                OpsSection.of(3L),                 // overdue: available
                OpsSection.unavailable("WP05 not ready"), // late: unavailable
                OpsSection.of(2L),                 // repeat/flagged: available
                OpsSection.unavailable("not used"),
                OpsSection.unavailable("not used"),
                OpsSection.unavailable("not used")
        );
        when(operationsDashboardService.dashboard()).thenReturn(opsRes);

        AdminDashboardResponse res = service.getDashboard("30d");

        // Overdue: available = true, count = 3
        assertThat(res.needsAttention().overdueBookings().available()).isTrue();
        assertThat(res.needsAttention().overdueBookings().count()).isEqualTo(3L);

        // Late: available = false (source unavailable), count = 0
        assertThat(res.needsAttention().lateCases().available()).isFalse();
        assertThat(res.needsAttention().lateCases().count()).isEqualTo(0L);

        // Repeat: available = true, count = 2
        assertThat(res.needsAttention().repeatCancellations().available()).isTrue();
        assertThat(res.needsAttention().repeatCancellations().count()).isEqualTo(2L);

        // Dispatch status is UNKNOWN
        assertThat(res.needsAttention().automatedDispatch().status()).isEqualTo("UNKNOWN");
        assertThat(res.needsAttention().automatedDispatch().healthy()).isFalse();
    }

    @Test
    @DisplayName("F4: Zero disputes — velocity metrics are zero, no errors")
    void zeroDisputesVelocityMetrics() {
        when(mongoTemplate.find(any(Query.class), eq(Dispute.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        stubOpsUnavailable();

        AdminDashboardResponse res = service.getDashboard("30d");

        assertThat(res.disputesRaisedVsResolved().available()).isTrue();
        assertThat(res.disputesRaisedVsResolved().resolutionVelocityPct()).isEqualTo(0.0);
        assertThat(res.disputesRaisedVsResolved().avgResolutionHours()).isEqualTo(0.0);
    }

    private void stubOpsUnavailable() {
        OperationsDashboard.Response opsRes = new OperationsDashboard.Response(
                OpsSection.unavailable("not connected"),
                OpsSection.unavailable("not connected"),
                OpsSection.unavailable("not connected"),
                OpsSection.unavailable("not connected"),
                OpsSection.unavailable("not connected"),
                OpsSection.unavailable("not connected")
        );
        when(operationsDashboardService.dashboard()).thenReturn(opsRes);
    }
}
