package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.format.DateTimeParseException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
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
     * Returns gross captured payment summaries grouped by historical
     * service category for an inclusive-start, exclusive-end interval.
     *
     * Legacy payments without a category snapshot are retained in a
     * separate group with a null category ID.
     */
    public List<CategoryGrossPaymentSummary> getCategoryGrossPaymentSummaries(
            Instant from,
            Instant to) {

        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "From timestamp must be before to timestamp");
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(capturedPaymentCriteria(from, to)),
                Aggregation.group("categoryId")
                        .count().as("paymentCount")
                        .sum("amount").as("totalAmount")
                        .sum(context -> invalidCategoryGrossAmountIndicator())
                                .as("invalidPaymentCount"));

        var results = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class);

        var summaries =
                new ArrayList<CategoryGrossPaymentSummary>();

        Set<String> processedCategories = new HashSet<>();

        for (Document result : results.getMappedResults()) {

            Object categoryValue = result.get("_id");

            if (categoryValue != null
                    && (!(categoryValue instanceof String categoryId)
                            || categoryId.isBlank())) {

                throw new IllegalStateException(
                        "Invalid historical payment category");
            }

            String categoryId = (String) categoryValue;

            if (!processedCategories.add(categoryId)) {
                throw new IllegalStateException(
                        "Duplicate category reporting group");
            }

            if (requireNonNegativeCategoryCount(
                    result.get("invalidPaymentCount")) != 0) {
                throw new IllegalStateException(
                        "Invalid individual category gross payment amount");
            }

            long count = requirePositiveCount(
                    result.get("paymentCount"),
                    "Invalid category payment count");

            BigDecimal volume = requirePositiveMoney(
                    result.get("totalAmount"),
                    "Invalid category payment aggregation result",
                    "Invalid category gross payment volume");

            summaries.add(new CategoryGrossPaymentSummary(
                    categoryId,
                    count,
                    volume.setScale(2),
                    "LKR"));
        }

        summaries.sort(Comparator.comparing(
                CategoryGrossPaymentSummary::categoryId,
                Comparator.nullsLast(
                        Comparator.naturalOrder())));

        return List.copyOf(summaries);
    }

    /**
     * Immutable gross captured payment summary for a historical category.
     * A null category ID represents payments without a verified snapshot.
     */
    public record CategoryGrossPaymentSummary(
            String categoryId,
            long count,
            BigDecimal volume,
            String currency) {
    }

    /**
     * Reports financial performance by historical service category.
     *
     * Membership is determined by verified payment capture time using
     * an inclusive-start, exclusive-end interval.
     *
     * Refund totals represent current cumulative successful refunds
     * against the captured payment cohort, not refund events occurring
     * within the reporting interval.
     *
     * Captured commission represents the original commission snapshot,
     * not refund-adjusted recognized commission.
     *
     * Legacy payments are retained under a null category ID.
     * Callers must enforce administrative authorization.
     */
    public List<CategoryFinancialPerformanceSummary>
            getCategoryFinancialPerformanceSummaries(
                    Instant from,
                    Instant to) {

        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "From timestamp must be before to timestamp");
        }

        var refundedPaymentIndicator = ConditionalOperators
                .when(Criteria.where("refundedAmount").gt(
                        new Decimal128(BigDecimal.ZERO)))
                .then(1)
                .otherwise(0);

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(capturedPaymentCriteria(from, to)),
                Aggregation.group("categoryId")
                        .count().as("capturedPaymentCount")
                        .sum("amount").as("grossVolume")
                        .sum(refundedPaymentIndicator)
                                .as("refundedPaymentCount")
                        .sum("refundedAmount").as("refundVolume")
                        .sum("commissionAmount").as("capturedCommission")
                        .sum(context -> invalidCategoryPaymentIndicator())
                                .as("invalidPaymentCount"));

        var results = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class);

        var summaries =
                new ArrayList<CategoryFinancialPerformanceSummary>();

        Set<String> processedCategories = new HashSet<>();

        for (Document result : results.getMappedResults()) {

            Object categoryValue = result.get("_id");

            if (categoryValue != null
                    && (!(categoryValue instanceof String categoryId)
                            || categoryId.isBlank())) {

                throw new IllegalStateException(
                        "Invalid historical payment category");
            }

            String categoryId = (String) categoryValue;

            if (!processedCategories.add(categoryId)) {
                throw new IllegalStateException(
                        "Duplicate category reporting group");
            }

            long invalidPaymentCount = requireNonNegativeCategoryCount(
                    result.get("invalidPaymentCount"));

            if (invalidPaymentCount != 0) {
                throw new IllegalStateException(
                        "Invalid category payment financial snapshot");
            }

            long capturedCount = requirePositiveCount(
                    result.get("capturedPaymentCount"),
                    "Invalid category captured payment count");

            long refundedCount = requireNonNegativeCategoryCount(
                    result.get("refundedPaymentCount"));

            BigDecimal grossVolume = requirePositiveMoney(
                    result.get("grossVolume"),
                    "Invalid category gross volume type",
                    "Invalid category gross volume")
                    .setScale(2);

            BigDecimal refundVolume = requireNonNegativeCategoryMoney(
                    result.get("refundVolume"),
                    "Invalid category refund volume");

            BigDecimal capturedCommission =
                    requireNonNegativeCategoryMoney(
                            result.get("capturedCommission"),
                            "Invalid category captured commission");

            if (refundedCount > capturedCount
                    || refundVolume.compareTo(grossVolume) > 0
                    || capturedCommission.compareTo(grossVolume) > 0
                    || (refundedCount == 0 && refundVolume.signum() != 0)
                    || (refundedCount > 0 && refundVolume.signum() <= 0)) {

                throw new IllegalStateException(
                        "Invalid category financial performance totals");
            }

            summaries.add(new CategoryFinancialPerformanceSummary(
                    categoryId,
                    capturedCount,
                    grossVolume,
                    refundedCount,
                    refundVolume,
                    grossVolume.subtract(refundVolume),
                    capturedCommission,
                    "LKR"));
        }

        summaries.sort(Comparator.comparing(
                CategoryFinancialPerformanceSummary::categoryId,
                Comparator.nullsLast(
                        Comparator.naturalOrder())));

        return List.copyOf(summaries);
    }

    /**
     * Returns combined financial totals for the same verified LKR
     * payment capture cohort within the requested interval.
     *
     * The interval is inclusive of the start and exclusive of the end.
     * Gross volume and captured commission use original payment snapshots.
     * Refund volume represents current cumulative successful refunds
     * against those payments, rather than period-specific refund events.
     *
     * Counts represent payment records, not distinct bookings.
     * Captured commission is not recognized or settled commission.
     * Callers must enforce administrative authorization.
     */
    public CapturedFinancialSummary getCapturedFinancialSummary(
            Instant from,
            Instant to) {

        Objects.requireNonNull(from, "From timestamp is required");
        Objects.requireNonNull(to, "To timestamp is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "From timestamp must be before to timestamp");
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(capturedPaymentCriteria(from, to)),
                Aggregation.group()
                        .count().as("capturedPaymentCount")
                        .sum("amount").as("grossVolume")
                        .sum("refundedAmount").as("refundVolume")
                        .sum("commissionAmount").as("capturedCommission")
                        .sum(context -> invalidCategoryPaymentIndicator())
                                .as("invalidPaymentCount"));

        var results = mongoTemplate.aggregate(
                aggregation,
                Payment.class,
                Document.class).getMappedResults();

        if (results.isEmpty()) {

            BigDecimal zero = BigDecimal.ZERO.setScale(2);

            return new CapturedFinancialSummary(
                    0L, zero, zero, zero, zero, "LKR");
        }

        if (results.size() != 1) {
            throw new IllegalStateException(
                    "Unexpected captured financial reporting groups");
        }

        Document result = results.get(0);

        long invalidPaymentCount = requireNonNegativeCategoryCount(
                result.get("invalidPaymentCount"));

        if (invalidPaymentCount != 0) {
            throw new IllegalStateException(
                    "Invalid captured payment financial snapshot");
        }

        long capturedCount = requirePositiveCount(
                result.get("capturedPaymentCount"),
                "Invalid captured payment count");

        BigDecimal grossVolume = requirePositiveMoney(
                result.get("grossVolume"),
                "Invalid captured gross volume type",
                "Invalid captured gross volume")
                .setScale(2);

        BigDecimal refundVolume = requireNonNegativeCategoryMoney(
                result.get("refundVolume"),
                "Invalid captured refund volume");

        BigDecimal capturedCommission = requireNonNegativeCategoryMoney(
                result.get("capturedCommission"),
                "Invalid captured commission");

        if (refundVolume.compareTo(grossVolume) > 0
                || capturedCommission.compareTo(grossVolume) > 0) {

            throw new IllegalStateException(
                    "Invalid captured financial summary totals");
        }

        return new CapturedFinancialSummary(
                capturedCount,
                grossVolume,
                refundVolume,
                grossVolume.subtract(refundVolume),
                capturedCommission,
                "LKR");
    }

    /**
     * Immutable financial totals for a verified payment capture cohort.
     */
    public record CapturedFinancialSummary(
            long capturedPaymentCount,
            BigDecimal grossVolume,
            BigDecimal refundVolume,
            BigDecimal netVolume,
            BigDecimal capturedCommission,
            String currency) {
    }

    /**
     * Returns one for an invalid persisted financial snapshot.
     * Validation is evaluated for every captured payment before
     * category totals are accepted.
     */
    private Document invalidCategoryGrossAmountIndicator() {
        Decimal128 zero = new Decimal128(BigDecimal.ZERO);
        Document valid = new Document("$and", List.of(
                validCategoryMoney("$amount"),
                new Document("$gt", List.of("$amount", zero))));
        return new Document("$cond", List.of(valid, 0, 1));
    }

    private Document invalidCategoryPaymentIndicator() {

        Decimal128 zero = new Decimal128(BigDecimal.ZERO);

        Document refund = new Document("$ifNull",
                List.of("$refundedAmount", zero));

        Document valid = new Document("$and", List.of(
                validCategoryMoney("$amount"),
                validCategoryMoney("$commissionAmount"),
                validCategoryMoney(refund),
                new Document("$gt", List.of("$amount", zero)),
                new Document("$lte",
                        List.of("$commissionAmount", "$amount")),
                new Document("$lte",
                        List.of(refund, "$amount")),
                new Document("$cond", List.of(
                        new Document("$eq", List.of(
                                "$status", "REFUNDED")),
                        new Document("$eq", List.of(refund, "$amount")),
                        true)),
                new Document("$cond", List.of(
                        new Document("$eq", List.of(
                                "$status", "PARTIALLY_REFUNDED")),
                        new Document("$and", List.of(
                                new Document("$gt", List.of(refund, zero)),
                                new Document("$lt", List.of(refund, "$amount")))),
                        true))));

        return new Document("$cond", List.of(valid, 0, 1));
    }

    /**
     * Validates finite Decimal128 monetary values without rounding.
     * The conditional guards arithmetic against malformed BSON types.
     */
    private Document validCategoryMoney(Object expression) {

        Decimal128 zero = new Decimal128(BigDecimal.ZERO);

        Document decimalType = new Document("$eq", List.of(
                new Document("$type", expression), "decimal"));

        Document finiteValue = new Document("$not", List.of(
                new Document("$in", List.of(
                        new Document("$toString", expression),
                        List.of("NaN", "Infinity", "-Infinity")))));

        Document validAmount = new Document("$and", List.of(
                new Document("$gte", List.of(expression, zero)),
                new Document("$eq", List.of(
                        expression,
                        new Document("$round",
                                List.of(expression, 2))))));

        return new Document("$cond", List.of(
                decimalType,
                new Document("$cond",
                        List.of(finiteValue, validAmount, false)),
                false));
    }

    /**
     * Validates a non-negative aggregation count.
     */
    private long requireNonNegativeCategoryCount(Object value) {

        if (!(value instanceof Integer)
                && !(value instanceof Long)) {

            throw new IllegalStateException(
                    "Invalid category refunded payment count");
        }

        long count = ((Number) value).longValue();

        if (count < 0) {
            throw new IllegalStateException(
                    "Invalid category refunded payment count");
        }

        return count;
    }

    /**
     * Validates category monetary totals without rounding.
     */
    private BigDecimal requireNonNegativeCategoryMoney(
            Object value,
            String errorMessage) {

        BigDecimal amount;

        if (value instanceof Decimal128 decimal) {
            amount = decimal.bigDecimalValue();

        } else if ((value instanceof Integer || value instanceof Long)
                && ((Number) value).longValue() == 0) {

            // MongoDB may return integer zero for absent summed values.
            amount = BigDecimal.ZERO;

        } else {
            throw new IllegalStateException(errorMessage);
        }

        if (amount.signum() < 0
                || amount.stripTrailingZeros().scale() > 2) {

            throw new IllegalStateException(errorMessage);
        }

        return amount.setScale(2);
    }

    /**
     * Immutable financial performance summary for a captured
     * payment cohort grouped by historical service category.
     */
    public record CategoryFinancialPerformanceSummary(
            String categoryId,
            long capturedPaymentCount,
            BigDecimal grossVolume,
            long refundedPaymentCount,
            BigDecimal refundVolume,
            BigDecimal netVolume,
            BigDecimal capturedCommission,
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