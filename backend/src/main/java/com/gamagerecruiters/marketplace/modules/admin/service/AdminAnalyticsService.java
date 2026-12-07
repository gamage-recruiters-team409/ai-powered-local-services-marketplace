package com.gamagerecruiters.marketplace.modules.admin.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.admin.domain.AdminAuditLog;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.AuditActivityItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.ChartSection;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.DailyBookingPoint;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.DisputeBreakdown;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.MetricItem;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminAnalyticsSummaryResponse.ValueCommissionPoint;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.security.Roles;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.DailyCount;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.SettlementState;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.CapturedFinancialSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.verification.service.VerificationAdminService;

/**
 * Super Admin Analytics summary service (FR-ADM-001 / SRS 13.1).
 * Returns real values for what exists today; unavailable dependencies return available: false.
 */
@Service
public class AdminAnalyticsService {

    private static final Logger log = LoggerFactory.getLogger(AdminAnalyticsService.class);
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    private final MongoTemplate mongoTemplate;
    private final Optional<VerificationAdminService> verificationAdminService;
    private final Optional<BookingStatsFacade> bookingStatsFacade;
    private final Optional<FinancialReportingFacade> financialReportingFacade;

    @Autowired
    public AdminAnalyticsService(MongoTemplate mongoTemplate,
                                 Optional<VerificationAdminService> verificationAdminService,
                                 Optional<BookingStatsFacade> bookingStatsFacade,
                                 Optional<FinancialReportingFacade> financialReportingFacade) {
        this.mongoTemplate = mongoTemplate;
        this.verificationAdminService = verificationAdminService;
        this.bookingStatsFacade = bookingStatsFacade != null ? bookingStatsFacade : Optional.empty();
        this.financialReportingFacade = financialReportingFacade != null ? financialReportingFacade : Optional.empty();
    }

    public AdminAnalyticsService(MongoTemplate mongoTemplate,
                                 Optional<VerificationAdminService> verificationAdminService) {
        this(mongoTemplate, verificationAdminService, Optional.empty(), Optional.empty());
    }

    public AdminAnalyticsSummaryResponse getSummary() {
        return getSummary(null);
    }

    public AdminAnalyticsSummaryResponse getSummary(String range) {
        Instant since = null;
        if (range != null && !range.isBlank() && !range.equalsIgnoreCase("all")) {
            Instant now = Instant.now();
            since = switch (range.trim().toLowerCase()) {
                case "day" -> now.minus(1, ChronoUnit.DAYS);
                case "week" -> now.minus(7, ChronoUnit.DAYS);
                case "month" -> now.minus(30, ChronoUnit.DAYS);
                default -> null;
            };
        }

        // Real dispute counts
        long underReview = countDisputeStatus(DisputeStatus.UNDER_REVIEW);
        long awaitingResponse = countDisputeStatus(DisputeStatus.AWAITING_RESPONSE);
        long appealed = countDisputeStatus(DisputeStatus.APPEALED);
        long manualReview = countManualReviewDisputes();
        long totalOpenDisputes = underReview + awaitingResponse + appealed;

        DisputeBreakdown breakdown = new DisputeBreakdown(underReview, awaitingResponse, appealed, manualReview);
        MetricItem openDisputes = MetricItem.available(totalOpenDisputes, "DisputeService");

        // Real admin accounts count
        long adminCount = mongoTemplate.count(
                Query.query(Criteria.where("role").in(Roles.ADMIN_ROLES)),
                User.class
        );
        MetricItem adminAccounts = MetricItem.available(adminCount, "AdminAccountService");

        // Pending verifications from WP02
        MetricItem pendingVerifications;
        if (verificationAdminService.isPresent()) {
            try {
                int count = verificationAdminService.get().getPendingVerifications().size();
                pendingVerifications = MetricItem.available(count, "VerificationAdminService");
            } catch (RuntimeException e) {
                log.warn("event=VERIFICATION_ADMIN_UNAVAILABLE cause={}", e.getClass().getSimpleName());
                pendingVerifications = MetricItem.unavailable("WP02 Provider Verification");
            }
        } else {
            pendingVerifications = MetricItem.unavailable("WP02 Provider Verification");
        }

        // Recent audit activity
        Query auditQuery = Query.query(new Criteria())
                .with(Sort.by(Sort.Direction.DESC, "createdAt"))
                .limit(5);
        List<AdminAuditLog> recentLogs = mongoTemplate.find(auditQuery, AdminAuditLog.class);
        List<AuditActivityItem> auditItems = recentLogs.stream()
                .map(l -> new AuditActivityItem(
                        l.getId(),
                        l.getActorId(),
                        l.getAction() != null ? l.getAction().name() : "ADMIN_ACTION",
                        l.getReason(),
                        l.getTargetUserId(),
                        l.getOutcome() != null ? l.getOutcome().name() : "SUCCESS",
                        l.getCreatedAt()
                ))
                .toList();

        // Real counts for Users, Providers, Bookings (filtered by range if provided)
        Query userQuery = new Query();
        Query providerQuery = new Query();
        Query bookingQuery = new Query();
        if (since != null) {
            Criteria dateCriteria = new Criteria().orOperator(
                    Criteria.where("createdAt").gte(Date.from(since)),
                    Criteria.where("createdAt").gte(since)
            );
            userQuery.addCriteria(dateCriteria);
            providerQuery.addCriteria(dateCriteria);
            bookingQuery.addCriteria(dateCriteria);
        }

        long userCount = mongoTemplate.count(userQuery, User.class);
        MetricItem users = MetricItem.available(userCount, "UserRepository");

        long providerCount = mongoTemplate.count(providerQuery, ProviderProfile.class);
        MetricItem providers = MetricItem.available(providerCount, "ProviderProfileRepository");

        long bookingCount = mongoTemplate.count(bookingQuery, Booking.class);
        MetricItem bookings = MetricItem.available(bookingCount, "BookingRepository");

        // Payment monetary aggregates (prefer WP07 FinancialReportingFacade; fall back to PaymentRepository aggregation)
        BigDecimal totalBookingValue = BigDecimal.ZERO;
        BigDecimal totalCommission = BigDecimal.ZERO;
        BigDecimal totalRefunds = BigDecimal.ZERO;
        boolean paymentsAvailable = false;
        String paymentSource = "PaymentRepository";

        if (financialReportingFacade.isPresent()) {
            try {
                Instant now = Instant.now();
                Instant from = since != null ? since : Instant.EPOCH;
                CapturedFinancialSummary summary = financialReportingFacade.get().getCapturedFinancialSummary(from, now);
                if (summary != null) {
                    if (summary.grossVolume() != null) totalBookingValue = summary.grossVolume();
                    if (summary.capturedCommission() != null) totalCommission = summary.capturedCommission();
                    if (summary.refundVolume() != null) totalRefunds = summary.refundVolume();
                    paymentSource = "WP07 FinancialReportingFacade";
                    paymentsAvailable = true;
                }
            } catch (Exception e) {
                log.warn("event=WP07_SUMMARY_FAILED cause={} — falling back to PaymentRepository", e.getMessage());
            }
        }
        if (!paymentsAvailable) {
            try {
                Criteria payCrit = Criteria.where("status").in(
                        PaymentStatus.CAPTURED, PaymentStatus.RELEASED, PaymentStatus.PARTIALLY_REFUNDED, PaymentStatus.REFUNDED
                );
                if (since != null) {
                    payCrit = new Criteria().andOperator(
                            payCrit,
                            new Criteria().orOperator(
                                    Criteria.where("createdAt").gte(Date.from(since)),
                                    Criteria.where("createdAt").gte(since)
                            )
                    );
                }
                Aggregation agg = Aggregation.newAggregation(
                        Aggregation.match(payCrit),
                        Aggregation.group()
                                .sum("amount").as("totalAmount")
                                .sum("commissionAmount").as("totalCommission")
                                .sum("refundedAmount").as("totalRefunds")
                );
                AggregationResults<Document> results = mongoTemplate.aggregate(agg, "payments", Document.class);
                Document doc = results != null ? results.getUniqueMappedResult() : null;
                if (doc != null) {
                    Object a = doc.get("totalAmount");
                    Object c = doc.get("totalCommission");
                    Object r = doc.get("totalRefunds");
                    if (a != null) totalBookingValue = new BigDecimal(a.toString());
                    if (c != null) totalCommission = new BigDecimal(c.toString());
                    if (r != null) totalRefunds = new BigDecimal(r.toString());
                }
                paymentsAvailable = true;
            } catch (Exception e) {
                log.warn("event=PAYMENT_AGGREGATION_FAILED cause={}", e.getMessage());
                paymentsAvailable = false;
            }
        }

        MetricItem bookingValue = paymentsAvailable
                ? MetricItem.available(totalBookingValue, paymentSource)
                : MetricItem.unavailable(paymentSource);
        MetricItem commission = paymentsAvailable
                ? MetricItem.available(totalCommission, paymentSource)
                : MetricItem.unavailable(paymentSource);
        MetricItem refunds = paymentsAvailable
                ? MetricItem.available(totalRefunds, paymentSource)
                : MetricItem.unavailable(paymentSource);

        // Charts: WP05 Bookings over time, WP05 Bookings by status, WP07 Booking value vs commission
        ChartSection<List<DailyBookingPoint>> bookingsOverTime = buildBookingsOverTime(range);
        ChartSection<Map<String, Long>> bookingsByStatus = buildBookingsByStatus();
        ChartSection<List<ValueCommissionPoint>> bookingValueVsCommission = buildValueVsCommission(range);

        return new AdminAnalyticsSummaryResponse(
                users,
                providers,
                bookings,
                bookingValue,
                commission,
                refunds,
                openDisputes,
                pendingVerifications,
                adminAccounts,
                breakdown,
                auditItems,
                bookingsOverTime,
                bookingsByStatus,
                bookingValueVsCommission
        );
    }

    private ChartSection<List<DailyBookingPoint>> buildBookingsOverTime(String range) {
        if (bookingStatsFacade.isEmpty()) {
            return ChartSection.unavailable("WP05 Booking System");
        }
        try {
            int days = "day".equalsIgnoreCase(range) ? 1 : ("month".equalsIgnoreCase(range) ? 30 : 7);
            LocalDate to = LocalDate.now(COLOMBO_ZONE);
            LocalDate from = to.minusDays(days - 1L);
            List<DailyCount> counts = bookingStatsFacade.get().countCreatedPerDay(from, to);
            List<DailyBookingPoint> points = counts == null ? List.of() : counts.stream()
                    .map(c -> new DailyBookingPoint(c.date() != null ? c.date().toString() : "", c.count()))
                    .toList();
            return ChartSection.available(points, "WP05 BookingStatsFacade");
        } catch (RuntimeException e) {
            log.warn("event=SUPERADMIN_BOOKINGS_OVER_TIME_FAILED cause={}", e.getMessage());
            return ChartSection.unavailable("WP05 Booking System");
        }
    }

    private ChartSection<Map<String, Long>> buildBookingsByStatus() {
        if (bookingStatsFacade.isEmpty()) {
            return ChartSection.unavailable("WP05 Booking System");
        }
        try {
            Map<BookingStatus, Long> raw = bookingStatsFacade.get().countByStatus();
            Map<String, Long> grouped = new LinkedHashMap<>();
            grouped.put("Awaiting", countStatus(raw, BookingStatus.PENDING_PROVIDER));
            grouped.put("Awaiting pay", countStatus(raw, BookingStatus.AWAITING_PAYMENT));
            grouped.put("Confirmed", countStatus(raw, BookingStatus.CONFIRMED));
            grouped.put("In progress", countStatus(raw, BookingStatus.IN_PROGRESS, BookingStatus.COMPLETION_PENDING));
            grouped.put("Completed", countStatus(raw, BookingStatus.COMPLETED));
            grouped.put("Cancelled", countStatus(raw, BookingStatus.CANCELLED_BY_CUSTOMER,
                    BookingStatus.CANCELLED_BY_PROVIDER, BookingStatus.DECLINED, BookingStatus.EXPIRED));
            grouped.put("Disputed", countStatus(raw, BookingStatus.DISPUTED,
                    BookingStatus.REFUNDED, BookingStatus.PARTIALLY_REFUNDED));
            return ChartSection.available(grouped, "WP05 BookingStatsFacade");
        } catch (RuntimeException e) {
            log.warn("event=SUPERADMIN_BOOKINGS_BY_STATUS_FAILED cause={}", e.getMessage());
            return ChartSection.unavailable("WP05 Booking System");
        }
    }

    private static long countStatus(Map<BookingStatus, Long> map, BookingStatus... statuses) {
        if (map == null) return 0L;
        long sum = 0L;
        for (BookingStatus s : statuses) {
            sum += map.getOrDefault(s, 0L);
        }
        return sum;
    }

    private ChartSection<List<ValueCommissionPoint>> buildValueVsCommission(String range) {
        if (financialReportingFacade.isEmpty()) {
            return ChartSection.unavailable("WP07 Payment Gateway");
        }
        try {
            String window = "month".equalsIgnoreCase(range) ? "30d" : "7d";
            Map<LocalDate, GrossPaymentSummary> perDay = financialReportingFacade.get().getPaymentsPerDay(window);
            List<ValueCommissionPoint> points = new ArrayList<>();
            if (perDay != null) {
                for (Map.Entry<LocalDate, GrossPaymentSummary> entry : perDay.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder())).toList()) {
                    LocalDate day = entry.getKey();
                    GrossPaymentSummary gross = entry.getValue();
                    BigDecimal val = gross != null && gross.volume() != null ? gross.volume() : BigDecimal.ZERO;
                    BigDecimal comm = BigDecimal.ZERO;
                    if (gross != null && gross.count() > 0) {
                        try {
                            Instant start = day.atStartOfDay(COLOMBO_ZONE).toInstant();
                            Instant end = day.plusDays(1).atStartOfDay(COLOMBO_ZONE).toInstant();
                            CapturedFinancialSummary daySummary =
                                    financialReportingFacade.get().getCapturedFinancialSummary(start, end);
                            if (daySummary != null && daySummary.capturedCommission() != null) {
                                comm = daySummary.capturedCommission();
                            }
                        } catch (RuntimeException ignored) { }
                    }
                    points.add(new ValueCommissionPoint(day.toString(), val, comm));
                }
            }
            return ChartSection.available(points, "WP07 FinancialReportingFacade");
        } catch (RuntimeException e) {
            log.warn("event=SUPERADMIN_VALUE_VS_COMM_FAILED cause={}", e.getMessage());
            return ChartSection.unavailable("WP07 Payment Gateway");
        }
    }

    private long countDisputeStatus(DisputeStatus status) {
        return mongoTemplate.count(Query.query(new Criteria().andOperator(
                Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                Criteria.where("status").is(status)
        )), Dispute.class);
    }

    private long countManualReviewDisputes() {
        return mongoTemplate.count(Query.query(new Criteria().andOperator(
                Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING),
                Criteria.where("settlement.state").in(SettlementState.MANUAL_REVIEW, SettlementState.REJECTED)
        )), Dispute.class);
    }
}
