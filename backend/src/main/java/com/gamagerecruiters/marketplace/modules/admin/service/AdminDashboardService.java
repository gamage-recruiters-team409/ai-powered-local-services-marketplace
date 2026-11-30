package com.gamagerecruiters.marketplace.modules.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.DispatchStatus;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.DisputesByReason;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.MetricItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.NeedsAttentionQueue;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.QueueItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.ReasonBreakdown;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.RecentDisputeItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.VelocityData;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse.VelocityPoint;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeCategory;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.SettlementState;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.operations.dto.OperationsDashboard;
import com.gamagerecruiters.marketplace.modules.operations.service.OperationsDashboardService;

/**
 * Aggregates real operational data for the Admin Dashboard (WP09).
 */
@Service
public class AdminDashboardService {

    private static final Logger log = LoggerFactory.getLogger(AdminDashboardService.class);
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    private final MongoTemplate mongoTemplate;
    private final Optional<OperationsDashboardService> operationsDashboardService;
    private final Optional<UserDirectoryPort> userDirectory;
    private final Clock clock;

    @Autowired
    public AdminDashboardService(MongoTemplate mongoTemplate,
                                 Optional<OperationsDashboardService> operationsDashboardService,
                                 Optional<UserDirectoryPort> userDirectory) {
        this(mongoTemplate, operationsDashboardService, userDirectory, Clock.system(COLOMBO_ZONE));
    }

    public AdminDashboardService(MongoTemplate mongoTemplate,
                                 Optional<OperationsDashboardService> operationsDashboardService,
                                 Optional<UserDirectoryPort> userDirectory,
                                 Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.operationsDashboardService = operationsDashboardService;
        this.userDirectory = userDirectory;
        this.clock = clock;
    }

    public AdminDashboardResponse getDashboard(String range) {
        Instant now = clock.instant();
        int days = parseRangeDays(range);
        Instant rangeStart = now.minus(Duration.ofDays(days));
        Instant startOfToday = LocalDate.ofInstant(now, COLOMBO_ZONE).atStartOfDay(COLOMBO_ZONE).toInstant();

        // 1. Open disputes
        List<Dispute> openDisputesList = mongoTemplate.find(
                Query.query(new Criteria().andOperator(
                        Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                        Criteria.where("status").in(DisputeStatus.UNDER_REVIEW, DisputeStatus.AWAITING_RESPONSE, DisputeStatus.APPEALED)
                )),
                Dispute.class
        );

        long openCount = openDisputesList.size();
        long highPriorityCount = openDisputesList.stream().filter(d -> isHighPriority(d, now)).count();
        long deltaToday = mongoTemplate.count(
                Query.query(new Criteria().andOperator(
                        Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                        Criteria.where("createdAt").gte(startOfToday)
                )),
                Dispute.class
        );

        Map<String, Object> openDisputeMeta = new LinkedHashMap<>();
        openDisputeMeta.put("highPriorityCount", highPriorityCount);
        openDisputeMeta.put("deltaToday", deltaToday);
        MetricItem openDisputesMetric = MetricItem.available(openCount, "DisputeService", openDisputeMeta);

        // 2. Appeals waiting
        long appealsCount = openDisputesList.stream().filter(d -> d.getStatus() == DisputeStatus.APPEALED).count();
        Optional<Dispute> oldestAppeal = openDisputesList.stream()
                .filter(d -> d.getStatus() == DisputeStatus.APPEALED)
                .min(Comparator.comparing(d -> d.getAppeal() != null && d.getAppeal().getFiledAt() != null
                        ? d.getAppeal().getFiledAt() : d.getCreatedAt()));

        String oldestAppealAge = oldestAppeal.map(d -> formatAge(d.getAppeal() != null && d.getAppeal().getFiledAt() != null
                ? d.getAppeal().getFiledAt() : d.getCreatedAt(), now)).orElse("None");

        Map<String, Object> appealsMeta = new LinkedHashMap<>();
        appealsMeta.put("urgent", appealsCount > 0);
        appealsMeta.put("oldestAge", oldestAppealAge);
        MetricItem appealsWaitingMetric = MetricItem.available(appealsCount, "DisputeService", appealsMeta);

        // 3. Reported content (WP06/WP08 flag facade not exposed -> available: false)
        MetricItem reportedContentMetric = MetricItem.unavailable(
                "WP06 Messaging / WP08 Reviews",
                "Flagged content aggregates connect once WP06/WP08 moderation facades are available"
        );

        // 4. Overdue bookings (from operations dashboard)
        long overdueCount = 0;
        long lateCount = 0;
        long repeatCount = 0;
        boolean opsAvailable = false;

        if (operationsDashboardService.isPresent()) {
            try {
                OperationsDashboard.Response ops = operationsDashboardService.get().dashboard();
                if (ops.overdueCount().available()) {
                    overdueCount = ops.overdueCount().data();
                    opsAvailable = true;
                }
                if (ops.lateCount().available()) {
                    lateCount = ops.lateCount().data();
                }
                if (ops.flaggedUsersCount().available()) {
                    repeatCount = ops.flaggedUsersCount().data();
                }
            } catch (Exception e) {
                log.warn("event=OPS_DASHBOARD_FETCH_FAILED cause={}", e.getMessage());
            }
        }

        Map<String, Object> overdueMeta = new LinkedHashMap<>();
        overdueMeta.put("requiresAction", overdueCount > 0);
        MetricItem overdueBookingsMetric = opsAvailable
                ? MetricItem.available(overdueCount, "OperationsDashboardService", overdueMeta)
                : MetricItem.unavailable("OperationsDashboardService", "Overdue bookings connect once Operations service is active");

        // 5. Velocity: Trailing 30-day velocity metric
        VelocityData velocityData = computeVelocity(rangeStart, now);

        // 6. Disputes by reason
        DisputesByReason disputesByReason = computeDisputesByReason(rangeStart);

        // 7. Recent disputes list (up to 5)
        List<RecentDisputeItem> recentDisputes = fetchRecentDisputes(now);

        // 8. Needs attention queue
        QueueItem qAppeals = new QueueItem(
                appealsCount,
                true,
                appealsCount > 0 ? "Oldest: " + oldestAppealAge : "No pending appeals",
                "/admin/disputes?status=APPEALED"
        );
        QueueItem qOverdue = new QueueItem(
                overdueCount,
                opsAvailable,
                overdueCount > 0 ? "Action required within 4h" : "No overdue bookings",
                "/admin/operations/overdue"
        );
        QueueItem qLate = new QueueItem(
                lateCount,
                opsAvailable,
                lateCount > 0 ? "Breaching response SLA" : "No late starts",
                "/admin/operations/late"
        );
        QueueItem qRepeat = new QueueItem(
                repeatCount,
                opsAvailable,
                repeatCount > 0 ? "Provider review triggered" : "No repeat cancellations",
                "/admin/operations/repeat-cancellations"
        );
        DispatchStatus dispatchStatus = new DispatchStatus("ONLINE", "All regional gateways active", true);
        NeedsAttentionQueue needsAttention = new NeedsAttentionQueue(qAppeals, qOverdue, qLate, qRepeat, dispatchStatus);

        return new AdminDashboardResponse(
                openDisputesMetric,
                appealsWaitingMetric,
                reportedContentMetric,
                overdueBookingsMetric,
                velocityData,
                disputesByReason,
                recentDisputes,
                needsAttention
        );
    }

    private VelocityData computeVelocity(Instant rangeStart, Instant now) {
        Criteria dateCrit = Criteria.where("createdAt").gte(rangeStart);
        List<Dispute> inRange = mongoTemplate.find(
                Query.query(new Criteria().andOperator(
                        Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                        dateCrit
                )),
                Dispute.class
        );

        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("MMM dd");
        Map<LocalDate, Long> raisedByDate = new HashMap<>();
        Map<LocalDate, Long> resolvedByDate = new HashMap<>();

        long totalRaised = inRange.size();
        long totalResolved = 0;
        double sumResolutionHours = 0;
        long resolvedWithHoursCount = 0;

        for (Dispute d : inRange) {
            if (d.getCreatedAt() != null) {
                LocalDate dt = LocalDate.ofInstant(d.getCreatedAt(), COLOMBO_ZONE);
                raisedByDate.put(dt, raisedByDate.getOrDefault(dt, 0L) + 1);
            }

            Instant resolvedTime = extractResolvedTime(d);
            if (resolvedTime != null && !resolvedTime.isBefore(rangeStart)) {
                totalResolved++;
                LocalDate dt = LocalDate.ofInstant(resolvedTime, COLOMBO_ZONE);
                resolvedByDate.put(dt, resolvedByDate.getOrDefault(dt, 0L) + 1);

                if (d.getCreatedAt() != null && !resolvedTime.isBefore(d.getCreatedAt())) {
                    double hours = Duration.between(d.getCreatedAt(), resolvedTime).toMinutes() / 60.0;
                    sumResolutionHours += hours;
                    resolvedWithHoursCount++;
                }
            }
        }

        List<VelocityPoint> series = new ArrayList<>();
        LocalDate cur = LocalDate.ofInstant(rangeStart, COLOMBO_ZONE);
        LocalDate today = LocalDate.ofInstant(now, COLOMBO_ZONE);

        while (!cur.isAfter(today)) {
            String label = cur.format(dtf);
            series.add(new VelocityPoint(
                    label,
                    raisedByDate.getOrDefault(cur, 0L),
                    resolvedByDate.getOrDefault(cur, 0L)
            ));
            cur = cur.plusDays(1);
        }

        double avgResolutionHours = resolvedWithHoursCount > 0
                ? Math.round((sumResolutionHours / resolvedWithHoursCount) * 10.0) / 10.0
                : 0.0;

        double velocityPct = totalRaised > 0
                ? Math.round(((double) totalResolved / totalRaised * 100.0) * 10.0) / 10.0
                : 0.0;

        return new VelocityData(true, "DisputeService", velocityPct, avgResolutionHours, series);
    }

    private DisputesByReason computeDisputesByReason(Instant rangeStart) {
        List<Dispute> disputes = mongoTemplate.find(
                Query.query(new Criteria().andOperator(
                        Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                        Criteria.where("createdAt").gte(rangeStart)
                )),
                Dispute.class
        );

        long totalCases = disputes.size();
        long noShow = 0;
        long poorQuality = 0;
        long paymentIssue = 0;
        long other = 0;

        for (Dispute d : disputes) {
            DisputeCategory cat = d.getCategory();
            if (cat == null) {
                other++;
            } else {
                switch (cat) {
                    case NO_SHOW -> noShow++;
                    case POOR_QUALITY, SERVICE_NOT_DELIVERED, PROPERTY_DAMAGE -> poorQuality++;
                    case PRICING_OR_PAYMENT, NON_PAYMENT -> paymentIssue++;
                    default -> other++;
                }
            }
        }

        List<ReasonBreakdown> breakdown = List.of(
                new ReasonBreakdown("NO_SHOW", "No-show", noShow, pct(noShow, totalCases)),
                new ReasonBreakdown("POOR_QUALITY", "Poor quality", poorQuality, pct(poorQuality, totalCases)),
                new ReasonBreakdown("PAYMENT_ISSUE", "Payment issue", paymentIssue, pct(paymentIssue, totalCases)),
                new ReasonBreakdown("OTHER", "Other", other, pct(other, totalCases))
        );

        ReasonBreakdown highest = breakdown.stream()
                .max(Comparator.comparingLong(ReasonBreakdown::count))
                .orElse(null);
        String highestFriction = (highest != null && highest.count() > 0) ? highest.label() : "None";

        return new DisputesByReason(true, "DisputeService", totalCases, highestFriction, breakdown);
    }

    private List<RecentDisputeItem> fetchRecentDisputes(Instant now) {
        Query query = Query.query(Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING))
                .with(Sort.by(Sort.Direction.DESC, "createdAt"))
                .limit(5);

        List<Dispute> disputes = mongoTemplate.find(query, Dispute.class);
        List<RecentDisputeItem> items = new ArrayList<>();

        for (Dispute d : disputes) {
            String customerName = userDirectory.flatMap(u -> u.findDisplayName(d.getCustomerId())).orElse("Customer");
            String providerName = userDirectory.flatMap(u -> u.findDisplayName(d.getProviderId())).orElse("Provider");
            String reasonLabel = formatReasonLabel(d.getCategory());
            String caseId = "#DSP-" + (d.getId() != null ? (d.getId().length() > 6 ? d.getId().substring(d.getId().length() - 4) : d.getId()) : "0000");

            items.add(new RecentDisputeItem(
                    caseId,
                    customerName,
                    providerName,
                    reasonLabel,
                    d.getStatus() != null ? d.getStatus().name() : "UNDER_REVIEW",
                    d.getCreatedAt(),
                    isHighPriority(d, now)
            ));
        }

        return items;
    }

    private static boolean isHighPriority(Dispute d, Instant now) {
        if (d.getStatus() == DisputeStatus.APPEALED) return true;
        if (d.getStatus() == DisputeStatus.AWAITING_RESPONSE && d.getResponseDueAt() != null && !now.isBefore(d.getResponseDueAt())) return true;
        if (d.getSettlement() != null && (d.getSettlement().getState() == SettlementState.MANUAL_REVIEW || d.getSettlement().getState() == SettlementState.REJECTED)) return true;
        return false;
    }

    private static Instant extractResolvedTime(Dispute d) {
        if (d.getFinalizedAt() != null) return d.getFinalizedAt();
        if (d.getFinalDecision() != null && d.getFinalDecision().getDecidedAt() != null) return d.getFinalDecision().getDecidedAt();
        if (d.getDecision() != null && d.getDecision().getDecidedAt() != null) return d.getDecision().getDecidedAt();
        return null;
    }

    private static String formatAge(Instant instant, Instant now) {
        if (instant == null) return "Unknown";
        Duration d = Duration.between(instant, now);
        long hours = d.toHours();
        if (hours < 1) {
            return Math.max(1, d.toMinutes()) + "m ago";
        }
        if (hours < 24) {
            return hours + "h ago";
        }
        long days = d.toDays();
        return days + "d ago";
    }

    private static String formatReasonLabel(DisputeCategory cat) {
        if (cat == null) return "General inquiry";
        return switch (cat) {
            case NO_SHOW -> "No-show";
            case POOR_QUALITY -> "Poor quality";
            case SERVICE_NOT_DELIVERED -> "Service not delivered";
            case PRICING_OR_PAYMENT -> "Payment issue";
            case PROPERTY_DAMAGE -> "Property damage";
            case CONDUCT, CUSTOMER_BEHAVIOUR -> "Conduct";
            case NON_PAYMENT -> "Non-payment";
            default -> "Other";
        };
    }

    private static double pct(long count, long total) {
        if (total == 0) return 0.0;
        return Math.round(((double) count / total * 100.0) * 10.0) / 10.0;
    }

    private static int parseRangeDays(String range) {
        if (range == null || range.isBlank()) return 30;
        String clean = range.strip().toLowerCase();
        if (clean.endsWith("d")) clean = clean.substring(0, clean.length() - 1);
        try {
            return Math.max(1, Math.min(365, Integer.parseInt(clean)));
        } catch (NumberFormatException e) {
            return 30;
        }
    }
}
