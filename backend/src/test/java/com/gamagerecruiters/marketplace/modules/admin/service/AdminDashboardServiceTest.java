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
        com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeAppeal appeal = new com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeAppeal();
        appeal.setFiledAt(NOW.minus(Duration.ofHours(18)));
        d2.setAppeal(appeal);

        Dispute d3 = new Dispute();
        d3.setId("dsp-3");
        d3.setStatus(DisputeStatus.RESOLVED_FINAL);
        d3.setCategory(DisputeCategory.PRICING_OR_PAYMENT);
        d3.setCreatedAt(NOW.minus(Duration.ofDays(2)));
        d3.setFinalizedAt(NOW.minus(Duration.ofDays(1)));

        // Mock open disputes query
        when(mongoTemplate.find(any(Query.class), eq(Dispute.class)))
                .thenReturn(List.of(d1, d2)) // For openDisputesList
                .thenReturn(List.of(d1, d2, d3)) // For velocity inRange
                .thenReturn(List.of(d1, d2, d3)) // For disputesByReason
                .thenReturn(List.of(d1, d2)); // For recent disputes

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
        assertThat(res.openDisputes().metadata().get("highPriorityCount")).isEqualTo(1L); // d2 is APPEALED
        assertThat(res.openDisputes().metadata().get("deltaToday")).isEqualTo(1L);

        // 2. Appeals waiting
        assertThat(res.appealsWaiting().available()).isTrue();
        assertThat(res.appealsWaiting().value()).isEqualTo(1L);
        assertThat(res.appealsWaiting().metadata().get("urgent")).isEqualTo(true);

        // 3. Reported content (unavailable)
        assertThat(res.reportedContent().available()).isFalse();
        assertThat(res.reportedContent().source()).isEqualTo("WP06 Messaging / WP08 Reviews");

        // 4. Overdue bookings
        assertThat(res.overdueBookings().available()).isTrue();
        assertThat(res.overdueBookings().value()).isEqualTo(7L);
        assertThat(res.overdueBookings().source()).isEqualTo("OperationsDashboardService");

        // 5. Velocity
        assertThat(res.disputesRaisedVsResolved().available()).isTrue();
        assertThat(res.disputesRaisedVsResolved().avgResolutionHours()).isEqualTo(24.0);

        // 6. Reasons breakdown
        assertThat(res.disputesByReason().available()).isTrue();
        assertThat(res.disputesByReason().totalCases()).isEqualTo(3L);
        assertThat(res.disputesByReason().distribution()).hasSize(4);

        // 7. Recent disputes
        assertThat(res.recentDisputes()).hasSize(2);
        assertThat(res.recentDisputes().get(0).customerName()).isEqualTo("Sarah Jenkins");
        assertThat(res.recentDisputes().get(0).providerName()).isEqualTo("CleanPro Ltd");

        // 8. Needs attention
        assertThat(res.needsAttention().overdueBookings().count()).isEqualTo(7L);
        assertThat(res.needsAttention().lateCases().count()).isEqualTo(5L);
        assertThat(res.needsAttention().repeatCancellations().count()).isEqualTo(4L);
    }
}
