package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.stream.Stream;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportRow;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminTransactionReportSummary;

/**
 * Provides read-only, paginated transaction reports for authorized
 * administrative integrations.
 *
 * Report membership is determined by payment creation time.
 * Financial totals include only verified payment captures.
 */
@Service
public class AdminTransactionReportService {

    private static final String CURRENCY = "LKR";

    private static final int MAX_PAGE_SIZE = 100;
    private static final long MAX_PAGE_OFFSET = 100_000L;

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private static final Set<PaymentStatus> CAPTURED_STATUSES = Set.of(
            PaymentStatus.CAPTURED,
            PaymentStatus.RELEASED,
            PaymentStatus.REFUND_PENDING,
            PaymentStatus.PARTIALLY_REFUNDED,
            PaymentStatus.REFUNDED);

    private final MongoTemplate mongoTemplate;

    private final BookingFacade bookingFacade;

    public AdminTransactionReportService(
            MongoTemplate mongoTemplate,
            BookingFacade bookingFacade) {

        this.mongoTemplate = Objects.requireNonNull(
                mongoTemplate, "MongoTemplate is required");

        this.bookingFacade = Objects.requireNonNull(
                bookingFacade, "BookingFacade is required");
    }

    /**
     * Retrieves a transaction report for an inclusive-start,
     * exclusive-end creation-time interval.
     *
     * Callers must enforce administrative authorization.
     */
    public AdminTransactionReportResponse getReport(
            Instant from,
            Instant to,
            int page,
            int size) {

        return getReport(from, to, page, size, null);
    }

    /**
     * Retrieves transactions filtered by historical service category.
     *
     * A null category ID includes all categories and legacy payments.
     * Callers must enforce administrative authorization.
     */
    public AdminTransactionReportResponse getReport(
            Instant from,
            Instant to,
            int page,
            int size,
            String categoryId) {

        validateRequest(from, to, page, size);
        validateCategoryFilter(categoryId);

        long totalElements = mongoTemplate.count(
                Query.query(reportCriteria(from, to, categoryId)),
                Payment.class);

        Query pageQuery = Query.query(
                reportCriteria(from, to, categoryId))
                .with(Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")))
                .skip((long) page * size)
                .limit(size);

        List<Payment> payments = mongoTemplate.find(
                pageQuery, Payment.class);

        Map<String, BookingParticipants> bookingCache = new HashMap<>();

        List<AdminTransactionReportRow> rows = payments.stream()
                .map(payment -> toRow(payment, bookingCache))
                .toList();

        AdminTransactionReportSummary summary = calculateSummary(
                from, to, totalElements, categoryId);

        long totalPages = totalElements / size;

        if (totalElements % size != 0) {
            totalPages++;
        }

        return new AdminTransactionReportResponse(
                from,
                to,
                summary,
                rows,
                page,
                size,
                totalElements,
                totalPages);
    }

    /**
     * Streams transaction rows for CSV export without recalculating
     * report summaries or loading the entire report into memory.
     *
     * Callers must enforce finance administrator authorization.
     * The supplied writer remains owned by the caller.
     */
    public void exportCsv(
            Instant from,
            Instant to,
            Writer writer) throws IOException {

        exportCsv(
                from,
                to,
                new BoundedReportWriter(writer),
                new ReconciliationExportBudget());
    }

    /**
     * Streams transaction rows for a historical service category.
     *
     * A null category ID exports all categories and legacy payments.
     * Callers must enforce finance administrator authorization.
     * The caller retains ownership of the supplied writer.
     */
    public void exportCsv(
            Instant from,
            Instant to,
            String categoryId,
            Writer writer) throws IOException {

        exportCsv(
                from,
                to,
                new BoundedReportWriter(writer),
                new ReconciliationExportBudget(),
                categoryId);
    }

    void exportCsv(
            Instant from,
            Instant to,
            Writer writer,
            ReconciliationExportBudget budget) throws IOException {

        exportCsv(from, to, writer, budget, null);
    }

    private void exportCsv(
            Instant from,
            Instant to,
            Writer writer,
            ReconciliationExportBudget budget,
            String categoryId) throws IOException {

        validateRequest(from, to, 0, MAX_PAGE_SIZE);
        validateCategoryFilter(categoryId);

        Objects.requireNonNull(writer, "CSV writer is required");

        Query query = Query.query(
                reportCriteria(from, to, categoryId))
                .with(Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")))
                .cursorBatchSize(MAX_PAGE_SIZE)
                .limit(budget.queryLimit());

        writer.write(
                "transactionId,bookingId,customerId,providerId,"
                        + "grossAmount,refundedAmount,currency,paymentMethod,"
                        + "platformCommissionFee,status,createdAt,paidAt\r\n");

        Map<String, BookingParticipants> bookingCache = new HashMap<>();

        try (Stream<Payment> payments = mongoTemplate.stream(
                query, Payment.class)) {

            var iterator = payments.iterator();

            while (iterator.hasNext()) {
                budget.consumeRecord();

                if (bookingCache.size() >= MAX_PAGE_SIZE) {
                    bookingCache.clear();
                }

                AdminTransactionReportRow row = toRow(
                        iterator.next(), bookingCache);

                writer.write(String.join(",",
                        csvText(row.transactionId()),
                        csvText(row.bookingId()),
                        csvText(row.customerId()),
                        csvText(row.providerId()),
                        row.grossAmount().toPlainString(),
                        row.refundedAmount().toPlainString(),
                        csvText(row.currency()),
                        csvText(row.paymentMethod()),
                        row.platformCommissionFee().toPlainString(),
                        csvText(row.status().name()),
                        csvText(row.createdAt().toString()),
                        csvText(row.paidAt() == null
                                ? null : row.paidAt().toString())));

                writer.write("\r\n");
            }
        }
    }

    /**
     * Escapes CSV text and neutralizes spreadsheet formula prefixes.
     */
    private String csvText(String value) {

        if (value == null) {
            return "";
        }

        String stripped = value.stripLeading();

        if ((!stripped.isEmpty()
                && "=+-@".indexOf(stripped.charAt(0)) >= 0)
                || value.startsWith("\t")
                || value.startsWith("\r")
                || value.startsWith("\n")) {

            value = "'" + value;
        }

        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    /**
     * Builds consistent criteria for report counts, rows,
     * financial summaries and CSV exports.
     */
    private Criteria reportCriteria(
            Instant from,
            Instant to,
            String categoryId) {

        Criteria criteria = Criteria.where("currency").is(CURRENCY)
                .and("createdAt").gte(from).lt(to);

        if (categoryId != null) {
            criteria.and("categoryId").is(categoryId);
        }

        return criteria;
    }

    /**
     * Rejects invalid category filters without inferring category IDs.
     */
    private void validateCategoryFilter(String categoryId) {

        if (categoryId != null && categoryId.isBlank()) {
            throw new IllegalArgumentException(
                    "Category ID must not be blank");
        }
    }

    private AdminTransactionReportRow toRow(
            Payment payment,
            Map<String, BookingParticipants> bookingCache) {

        String paymentId = requireIdentifier(
                payment.getId(), "Payment ID");

        String bookingId = requireIdentifier(
                payment.getBookingId(), "Booking ID");

        BookingParticipants booking = bookingCache.computeIfAbsent(
                bookingId,
                bookingFacade::getBookingParticipants);

        if (booking == null
                || !bookingId.equals(booking.bookingId())) {

            throw new IllegalStateException(
                    "Payment booking information is inconsistent");
        }

        String customerId = requireIdentifier(
                booking.customerId(), "Booking customer ID");

        String providerId = requireIdentifier(
                booking.providerId(), "Booking provider ID");

        if (payment.getCustomerId() != null
                && !customerId.equals(payment.getCustomerId())) {

            throw new IllegalStateException(
                    "Payment customer does not match booking customer");
        }

        if (!CURRENCY.equals(payment.getCurrency())) {
            throw new IllegalStateException(
                    "Unexpected transaction currency");
        }

        BigDecimal grossAmount = requireMoney(
                payment.getAmount(), "Payment amount");

        BigDecimal commission = requireMoney(
                payment.getCommissionAmount(), "Commission amount");

        BigDecimal refunded = payment.getRefundedAmount() == null
                ? ZERO
                : requireMoney(
                        payment.getRefundedAmount(),
                        "Refunded amount");

        if (grossAmount.signum() <= 0
                || commission.compareTo(grossAmount) > 0
                || refunded.compareTo(grossAmount) > 0) {

            throw new IllegalStateException(
                    "Invalid transaction financial snapshot");
        }

        PaymentStatus status = Objects.requireNonNull(
                payment.getStatus(), "Payment status is required");

        Instant createdAt = Objects.requireNonNull(
                payment.getCreatedAt(),
                "Payment creation timestamp is required");

        return new AdminTransactionReportRow(
                paymentId,
                bookingId,
                customerId,
                providerId,
                grossAmount,
                refunded,
                CURRENCY,
                payment.getPaymentMethod(),
                commission,
                status,
                createdAt,
                payment.getPaidAt());
    }

    /**
     * Aggregates verified captures across the complete filtered
     * transaction population, independently of page size.
     */
    private AdminTransactionReportSummary calculateSummary(
            Instant from,
            Instant to,
            long totalTransactions,
            String categoryId) {

        Criteria criteria = reportCriteria(from, to, categoryId)
                .and("paidAt").ne(null)
                .and("status").in(CAPTURED_STATUSES);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group()
                        .count().as("capturedCount")
                        .sum("amount").as("grossVolume")
                        .sum("refundedAmount").as("refundVolume")
                        .sum("commissionAmount").as("capturedCommission"));

        Document result = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class)
                .getUniqueMappedResult();

        if (result == null) {
            return new AdminTransactionReportSummary(
                    totalTransactions,
                    0L,
                    ZERO,
                    ZERO,
                    ZERO,
                    ZERO,
                    CURRENCY);
        }

        long capturedCount = requireCount(
                result.get("capturedCount"));

        BigDecimal grossVolume = readMoney(
                result.get("grossVolume"), "Gross volume");

        BigDecimal refundVolume = readMoney(
                result.get("refundVolume"), "Refund volume");

        BigDecimal capturedCommission = readMoney(
                result.get("capturedCommission"),
                "Captured commission");

        if (capturedCount <= 0
                || grossVolume.signum() <= 0
                || refundVolume.compareTo(grossVolume) > 0
                || capturedCommission.compareTo(grossVolume) > 0) {

            throw new IllegalStateException(
                    "Invalid transaction report aggregation");
        }

        return new AdminTransactionReportSummary(
                totalTransactions,
                capturedCount,
                grossVolume,
                refundVolume,
                grossVolume.subtract(refundVolume),
                capturedCommission,
                CURRENCY);
    }

    private void validateRequest(
            Instant from,
            Instant to,
            int page,
            int size) {

        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "From timestamp must be before to timestamp");
        }

        if (page < 0 || (long) page * size > MAX_PAGE_OFFSET) {
            throw new IllegalArgumentException(
                    "Page must not be negative and offset must not exceed 100000");
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100");
        }
    }

    private String requireIdentifier(
            String value,
            String fieldName) {

        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    fieldName + " is missing");
        }

        return value;
    }

    private BigDecimal requireMoney(
            BigDecimal value,
            String fieldName) {

        if (value == null
                || value.signum() < 0
                || value.stripTrailingZeros().scale() > 2) {

            throw new IllegalStateException(
                    "Invalid " + fieldName);
        }

        return value.setScale(2);
    }

    private BigDecimal readMoney(
            Object value,
            String fieldName) {

        if (value instanceof Decimal128 decimal) {
            return requireMoney(
                    decimal.bigDecimalValue(), fieldName);
        }

        // MongoDB may return an integer zero when all summed
        // refund values are absent.
        if ((value instanceof Integer || value instanceof Long)
                && ((Number) value).longValue() == 0) {

            return ZERO;
        }

        throw new IllegalStateException(
                "Invalid aggregation value for " + fieldName);
    }

    private long requireCount(Object value) {

        if (!(value instanceof Integer)
                && !(value instanceof Long)) {

            throw new IllegalStateException(
                    "Invalid transaction count");
        }

        long count = ((Number) value).longValue();

        if (count < 0) {
            throw new IllegalStateException(
                    "Transaction count must not be negative");
        }

        return count;
    }
}