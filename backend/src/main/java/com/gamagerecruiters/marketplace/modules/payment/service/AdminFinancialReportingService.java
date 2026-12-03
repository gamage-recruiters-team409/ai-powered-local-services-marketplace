package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.format.DateTimeParseException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;

/**
 * Provides read-only financial reporting queries for administrative
 * integrations.
 *
 * Financial aggregations are performed at database level without
 * modifying payment records.
 */
@Service
public class AdminFinancialReportingService {

    private final MongoTemplate mongoTemplate;

    public AdminFinancialReportingService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = Objects.requireNonNull(
                mongoTemplate, "MongoTemplate is required");
    }

    /**
     * Returns the number of persisted payment records grouped by status.
     *
     * All supported statuses are included, including those with no records.
     * Counts represent payment records rather than distinct bookings.
     */
    public Map<String, Long> getPaymentStatusDistribution() {

        Map<String, Long> distribution = new LinkedHashMap<>();

        for (PaymentStatus status : PaymentStatus.values()) {
            distribution.put(status.name(), 0L);
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.group("status")
                        .count()
                        .as("count"));

        var results = mongoTemplate.aggregate(
                aggregation,
                mongoTemplate.getCollectionName(Payment.class),
                Document.class);

        for (Document result : results.getMappedResults()) {

            String status = result.getString("_id");
            Object countValue = result.get("count");

            if (status == null || !distribution.containsKey(status)) {
                throw new IllegalStateException(
                        "Unexpected payment status in reporting data");
            }

            if (!(countValue instanceof Number count)
                    || count.longValue() < 0) {
                throw new IllegalStateException(
                        "Invalid payment status count");
            }

            distribution.put(status, count.longValue());
        }

        return Collections.unmodifiableMap(distribution);
    }

/**
     * Retrieves a bounded list of recent LKR payment records
     * for internal administrative reporting.
     *
     * Results are ordered by creation timestamp and payment ID
     * descending to ensure deterministic ordering.
     * Callers must enforce administrative authorization and map
     * records to an approved response DTO before exposure.
     */
    public List<Payment> getRecentPaymentRecords(int limit) {

        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException(
                    "Transaction limit must be between 1 and 100");
        }

        Query query = Query.query(
                Criteria.where("currency").is("LKR"));

        query.with(Sort.by(
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id")));

        query.limit(limit);

        return List.copyOf(
                mongoTemplate.find(query, Payment.class));
    }

    /**
     * Returns the count and gross volume of verified LKR captures
     * within an inclusive-start, exclusive-end reporting interval.
     *
     * Completed refunds do not reduce the original gross volume.
     * The count represents payment records, not distinct bookings.
     */
    public GrossPaymentSummary getGrossPaymentSummary(
            Instant from,
            Instant to) {

        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "From timestamp must be before to timestamp");
        }

        Criteria criteria = capturedPaymentCriteria(from, to);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group()
                        .count().as("paymentCount")
                        .sum("amount").as("totalAmount"));

        Document result = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class)
                .getUniqueMappedResult();

        if (result == null) {
            return new GrossPaymentSummary(
                    0L,
                    BigDecimal.ZERO.setScale(2),
                    "LKR");
        }

        Object countValue = result.get("paymentCount");
        Object amountValue = result.get("totalAmount");

        long count = requirePositiveCount(
                countValue, "Invalid captured payment count");

        BigDecimal volume = requirePositiveMoney(
                amountValue,
                "Invalid gross payment aggregation result",
                "Invalid gross captured payment volume");

        return new GrossPaymentSummary(
                count,
                volume.setScale(2),
                "LKR");
    }

    /**
     * Immutable gross payment reporting result.
     */
    public record GrossPaymentSummary(
            long count,
            BigDecimal volume,
            String currency) {
    }

    /**
     * Retrieves daily captured payment counts and gross volumes
     * using a single database aggregation.
     *
     * The interval is inclusive of the start date and exclusive
     * of the end date. Days without captures return zero values.
     */
    public Map<LocalDate, GrossPaymentSummary> getDailyPaymentSummaries(
            LocalDate from,
            LocalDate to,
            ZoneId zoneId) {

        Objects.requireNonNull(from, "From date is required");
        Objects.requireNonNull(to, "To date is required");
        Objects.requireNonNull(zoneId, "Reporting timezone is required");

        long days = ChronoUnit.DAYS.between(from, to);

        if (days < 1 || days > 90) {
            throw new IllegalArgumentException(
                    "Reporting interval must contain 1 to 90 days");
        }

        Instant start = from.atStartOfDay(zoneId).toInstant();
        Instant end = to.atStartOfDay(zoneId).toInstant();

        Map<LocalDate, GrossPaymentSummary> summaries =
                new LinkedHashMap<>();

        for (LocalDate date = from;
                date.isBefore(to);
                date = date.plusDays(1)) {

            summaries.put(date, new GrossPaymentSummary(
                    0L,
                    BigDecimal.ZERO.setScale(2),
                    "LKR"));
        }

        if (start.equals(end)) {
            return Collections.unmodifiableMap(summaries);
        }

        Criteria criteria = capturedPaymentCriteria(start, end);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                context -> new Document("$group",
                        new Document("_id",
                                new Document("$dateToString",
                                        new Document("format", "%Y-%m-%d")
                                                .append("date", "$paidAt")
                                                .append("timezone", zoneId.getId())))
                                .append("paymentCount",
                                        new Document("$sum", 1))
                                .append("totalAmount",
                                        new Document("$sum", "$amount"))));

        var results = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class);

        Set<LocalDate> processedDates =
                new HashSet<>();

        for (Document result : results.getMappedResults()) {

            String dateValue = result.getString("_id");

            if (dateValue == null) {
                throw new IllegalStateException(
                        "Missing daily reporting date");
            }

            LocalDate date;

            try {
                date = LocalDate.parse(dateValue);
            } catch (DateTimeParseException exception) {
                throw new IllegalStateException(
                        "Invalid daily reporting date", exception);
            }

            if (!summaries.containsKey(date)
                    || !processedDates.add(date)) {
                throw new IllegalStateException(
                        "Unexpected or duplicate daily reporting date");
            }

            Object countValue = result.get("paymentCount");
            Object amountValue = result.get("totalAmount");

            long count = requirePositiveCount(
                    countValue, "Invalid daily payment count");

            BigDecimal volume = requirePositiveMoney(
                    amountValue,
                    "Invalid daily payment volume",
                    "Invalid daily payment volume");

            summaries.put(date, new GrossPaymentSummary(
                    count,
                    volume.setScale(2),
                    "LKR"));
        }

        return Collections.unmodifiableMap(summaries);
    }

    /**
     * Returns the count and total requested amount of unresolved
     * LKR refund operations awaiting processing or reconciliation.
     *
     * Successfully completed and definitively failed operations
     * are excluded from the pending refund summary.
     */
    public PendingRefundSummary getPendingRefundSummary() {

        Criteria criteria = Criteria.where("currency").is("LKR")
                .and("status").in(
                        RefundStatus.PENDING,
                        RefundStatus.PROCESSING,
                        RefundStatus.REQUIRES_RECONCILIATION);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group()
                        .count().as("refundCount")
                        .sum("amount").as("totalAmount"));

        Document result = mongoTemplate.aggregate(
                aggregation,
                RefundOperation.class,
                Document.class)
                .getUniqueMappedResult();

        if (result == null) {
            return new PendingRefundSummary(
                    0L,
                    BigDecimal.ZERO.setScale(2),
                    "LKR");
        }

        Object countValue = result.get("refundCount");
        Object amountValue = result.get("totalAmount");

        long count = requirePositiveCount(
                countValue, "Invalid pending refund count");

        BigDecimal amount = requirePositiveMoney(
                amountValue,
                "Invalid pending refund aggregation result",
                "Invalid pending refund amount");

        return new PendingRefundSummary(
                count,
                amount.setScale(2),
                "LKR");
    }

    /**
     * Immutable summary of unresolved refund operations.
     */
    public record PendingRefundSummary(
            long count,
            BigDecimal amount,
            String currency) {
    }

    /**
     * Shared filter for verified LKR payment captures.
     */
    private Criteria capturedPaymentCriteria(
            Instant from, Instant to) {

        return Criteria.where("currency").is("LKR")
                .and("paidAt").gte(from).lt(to)
                .and("status").in(
                        PaymentStatus.CAPTURED,
                        PaymentStatus.RELEASED,
                        PaymentStatus.REFUND_PENDING,
                        PaymentStatus.PARTIALLY_REFUNDED,
                        PaymentStatus.REFUNDED);
    }

    /**
     * Validates the count returned by a non-empty aggregation group.
     */
    private long requirePositiveCount(
            Object value, String errorMessage) {

        if (!(value instanceof Integer)
                && !(value instanceof Long)) {
            throw new IllegalStateException(errorMessage);
        }

        long count = ((Number) value).longValue();

        if (count <= 0) {
            throw new IllegalStateException(errorMessage);
        }

        return count;
    }

    /**
     * Validates monetary aggregation results without rounding.
     */
    private BigDecimal requirePositiveMoney(
            Object value,
            String typeErrorMessage,
            String amountErrorMessage) {

        if (!(value instanceof Decimal128 decimal)) {
            throw new IllegalStateException(typeErrorMessage);
        }

        BigDecimal amount = decimal.bigDecimalValue();

        if (amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalStateException(amountErrorMessage);
        }

        return amount;
    }
}