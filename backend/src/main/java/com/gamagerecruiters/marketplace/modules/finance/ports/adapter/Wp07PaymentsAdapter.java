package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.PaymentPoint;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceDashboardResponse.TransactionItem;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;
import com.gamagerecruiters.marketplace.modules.finance.ports.FinancePaymentsPort;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionResponse;
import com.gamagerecruiters.marketplace.modules.payment.service.AdminFinancialReportingService.GrossPaymentSummary;
import com.gamagerecruiters.marketplace.modules.payment.service.FinancialReportingFacade;

/**
 * Real adapter for WP07 payments, daily volume, status distribution, and recent transactions.
 */
@Component
@Primary
public class Wp07PaymentsAdapter implements FinancePaymentsPort {

    public static final String SOURCE = "WP07 FinancialReportingFacade";
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");
    private static final DateTimeFormatter TX_DATE_FMT =
            DateTimeFormatter.ofPattern("MMM dd, yyyy HH:mm").withZone(COLOMBO_ZONE);

    private final FinancialReportingFacade reportingFacade;

    public Wp07PaymentsAdapter(FinancialReportingFacade reportingFacade) {
        this.reportingFacade = Objects.requireNonNull(reportingFacade, "reportingFacade must not be null");
    }

    @Override
    public MetricValue<Object> getPaymentsToday() {
        GrossPaymentSummary summary = reportingFacade.getPaymentsToday();
        BigDecimal volume = summary != null && summary.volume() != null ? summary.volume() : BigDecimal.ZERO;
        return MetricValue.of(volume, SOURCE);
    }

    @Override
    public MetricValue<List<PaymentPoint>> getPaymentsPerDay(String window) {
        String wp07Window = normalizeWindow(window);
        Map<LocalDate, GrossPaymentSummary> perDay = reportingFacade.getPaymentsPerDay(wp07Window);
        if (perDay == null) {
            return MetricValue.of(List.of(), SOURCE);
        }
        List<PaymentPoint> points = perDay.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .map(e -> new PaymentPoint(
                        e.getKey().toString(),
                        e.getValue() != null && e.getValue().volume() != null ? e.getValue().volume() : BigDecimal.ZERO))
                .toList();
        return MetricValue.of(points, SOURCE);
    }

    @Override
    public MetricValue<Map<String, Long>> getPaymentStatusDistribution() {
        Map<String, Long> raw = reportingFacade.getPaymentStatusDistribution();
        Map<String, Long> normalized = new LinkedHashMap<>();
        long paid = 0L;
        long pending = 0L;
        long refunded = 0L;
        long failed = 0L;
        if (raw != null) {
            for (Map.Entry<String, Long> entry : raw.entrySet()) {
                long count = entry.getValue() == null ? 0L : entry.getValue();
                String key = entry.getKey() == null ? "" : entry.getKey().toUpperCase();
                switch (key) {
                    case "CAPTURED", "RELEASED", "PAID" -> paid += count;
                    case "INITIATED", "AUTHORIZED", "REFUND_PENDING", "PENDING" -> pending += count;
                    case "REFUNDED", "PARTIALLY_REFUNDED" -> refunded += count;
                    case "FAILED" -> failed += count;
                    default -> pending += count;
                }
            }
        }
        normalized.put("PAID", paid);
        normalized.put("PENDING", pending);
        normalized.put("REFUNDED", refunded);
        normalized.put("FAILED", failed);
        return MetricValue.of(normalized, SOURCE);
    }

    @Override
    public MetricValue<List<TransactionItem>> getRecentTransactions(int limit) {
        List<AdminTransactionResponse> raw = reportingFacade.getRecentTransactions(limit);
        if (raw == null) {
            return MetricValue.of(List.of(), SOURCE);
        }
        List<TransactionItem> items = raw.stream()
                .map(tx -> new TransactionItem(
                        shortRef(tx.transactionId()),
                        tx.bookingId() != null ? "#" + shortRef(tx.bookingId()) : "—",
                        tx.bookingId() != null ? "Booking " + shortRef(tx.bookingId()) : "Customer",
                        tx.amount() != null ? tx.amount() : BigDecimal.ZERO,
                        mapDisplayStatus(tx.status()),
                        tx.timestamp() != null ? TX_DATE_FMT.format(tx.timestamp()) : "—"))
                .toList();
        return MetricValue.of(items, SOURCE);
    }

    private static String normalizeWindow(String window) {
        if (window == null) return "14d";
        return switch (window.trim().toLowerCase()) {
            case "7", "7d" -> "7d";
            case "30", "30d" -> "30d";
            case "90", "90d", "quarter" -> "90d";
            default -> "14d";
        };
    }

    private static String mapDisplayStatus(PaymentStatus status) {
        if (status == null) return "Pending";
        return switch (status) {
            case CAPTURED, RELEASED -> "Paid";
            case REFUNDED, PARTIALLY_REFUNDED -> "Refunded";
            case FAILED -> "Failed";
            case INITIATED, AUTHORIZED, REFUND_PENDING -> "Pending";
        };
    }

    private static String shortRef(String id) {
        if (id == null || id.isBlank()) return "—";
        return id.length() > 8 ? id.substring(id.length() - 8).toUpperCase() : id;
    }
}
