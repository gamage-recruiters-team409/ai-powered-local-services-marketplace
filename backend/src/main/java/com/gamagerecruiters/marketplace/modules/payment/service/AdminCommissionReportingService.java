package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;

/**
 * Read-only reporting of retained commission for payments whose
 * earnings were recognized during a specified reporting interval.
 *
 * Successful refunds reduce the retained commission of the original
 * recognition cohort. This is not a period-based accounting journal.
 */
@Service
public class AdminCommissionReportingService {

    private static final String CURRENCY = "LKR";

    private static final int BATCH_SIZE = 100;

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final MongoTemplate mongoTemplate;

    private final ProviderItemizedEarningsService itemizedEarningsService;

    public AdminCommissionReportingService(
            MongoTemplate mongoTemplate,
            ProviderItemizedEarningsService itemizedEarningsService) {

        this.mongoTemplate = Objects.requireNonNull(
                mongoTemplate, "MongoTemplate is required");

        this.itemizedEarningsService = Objects.requireNonNull(
                itemizedEarningsService,
                "Itemized earnings service is required");
    }

    /**
     * Calculates current retained commission for earnings recognized
     * within an inclusive-start, exclusive-end interval.
     *
     * Streams recognition records and processes bounded batches.
     */
    public CommissionSummary getRecognizedCommission(
            Instant from,
            Instant to) {

        Objects.requireNonNull(from, "Start date is required");
        Objects.requireNonNull(to, "End date is required");

        if (!from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "Start date must precede end date");
        }

        Query query = Query.query(
                Criteria.where("currency").is(CURRENCY)
                        .and("eventType")
                        .is(EarningsLedgerEventType.EARNING_PENDING)
                        .and("createdAt").gte(from).lt(to))
                .with(Sort.by(
                        Sort.Order.asc("eventKey"),
                        Sort.Order.asc("id")))
                .cursorBatchSize(BATCH_SIZE);

        BigDecimal total = ZERO;
        long recognizedCount = 0L;

        String previousEventKey = null;

        List<EarningsLedgerEntry> batch = new ArrayList<>(BATCH_SIZE);

        try (Stream<EarningsLedgerEntry> stream = mongoTemplate.stream(
                query, EarningsLedgerEntry.class)) {

            var iterator = stream.iterator();

            while (iterator.hasNext()) {

                EarningsLedgerEntry entry = iterator.next();

                validateRecognition(entry);

                // Identical event keys are adjacent in the sorted stream.
                // The database also enforces event-key uniqueness.
                if (entry.getEventKey().equals(previousEventKey)) {
                    throw new IllegalStateException(
                            "Duplicate payment earnings recognition");
                }

                previousEventKey = entry.getEventKey();

                batch.add(entry);

                recognizedCount = Math.incrementExact(
                        recognizedCount);

                if (batch.size() == BATCH_SIZE) {

                    total = total.add(calculateBatch(batch));

                    batch.clear();
                }
            }

            if (!batch.isEmpty()) {
                total = total.add(calculateBatch(batch));
            }
        }

        return new CommissionSummary(
                recognizedCount,
                total.setScale(2),
                CURRENCY);
    }

    /**
     * Reuses the authoritative refund-adjusted commission calculation.
     */
    private BigDecimal calculateBatch(
            List<EarningsLedgerEntry> entries) {

        Set<String> paymentIds = new HashSet<>();

        for (EarningsLedgerEntry entry : entries) {

            if (!paymentIds.add(entry.getPaymentId())) {
                throw new IllegalStateException(
                        "Duplicate payment earnings recognition");
            }
        }

        Map<String, List<EarningsLedgerEntry>> byProvider = entries.stream()
                .collect(Collectors.groupingBy(
                        EarningsLedgerEntry::getProviderId));

        BigDecimal total = ZERO;

        for (var provider : byProvider.entrySet()) {

            BigDecimal commission = itemizedEarningsService
                    .calculateTotalCommissionDeducted(
                            provider.getKey(),
                            provider.getValue());

            if (commission == null
                    || commission.signum() < 0
                    || commission.stripTrailingZeros().scale() > 2) {

                throw new IllegalStateException(
                        "Invalid recognized commission amount");
            }

            total = total.add(commission);
        }

        return total;
    }

    private void validateRecognition(EarningsLedgerEntry entry) {

        if (entry == null
                || entry.getEventType() != EarningsLedgerEventType.EARNING_PENDING
                || !CURRENCY.equals(entry.getCurrency())
                || entry.getPaymentId() == null
                || entry.getPaymentId().isBlank()
                || entry.getProviderId() == null
                || entry.getProviderId().isBlank()
                || entry.getBookingId() == null
                || entry.getBookingId().isBlank()
                || entry.getCreatedAt() == null
                || !("earning-pending:" + entry.getPaymentId())
                        .equals(entry.getEventKey())) {

            throw new IllegalStateException(
                    "Invalid earnings recognition record");
        }
    }

    /**
     * Retained commission and recognized payment count.
     */
    public record CommissionSummary(
            long recognizedPaymentCount,
            BigDecimal amount,
            String currency) {
    }
}