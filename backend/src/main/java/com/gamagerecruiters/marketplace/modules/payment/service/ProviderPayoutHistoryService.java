package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.aggregation.FacetOperation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.PayoutResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutHistoryResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutResponse;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

/**
 * Provides authenticated, provider-scoped payout history and financial
 * summaries without modifying payout or earnings records.
 */
@Service
public class ProviderPayoutHistoryService {

    private static final int MAX_SEARCH_LENGTH = 128;
    private static final long MAX_PAGE_OFFSET = 100_000L;

    private final MongoTemplate mongoTemplate;
    private final ProviderProfileRepository providerProfileRepository;

    public ProviderPayoutHistoryService(
            MongoTemplate mongoTemplate,
            ProviderProfileRepository providerProfileRepository) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
        this.providerProfileRepository = Objects.requireNonNull(providerProfileRepository);
    }

    /**
     * Retrieves filtered payout history and summaries for the
     * authenticated provider.
     *
     * Date filters apply to the original payout request timestamp.
     * The lower boundary is inclusive and the upper boundary exclusive.
     */
    public ProviderPayoutHistoryResponse getHistory(
            String authenticatedUserId,
            String search,
            PayoutStatus status,
            Instant from,
            Instant to,
            int page,
            int size) {

        validateFilters(search, from, to, page, size);

        String providerId = resolveFinancialProviderId(authenticatedUserId);

        Criteria criteria = buildCriteria(
                providerId, search, status, from, to);

        HistoryFacet result = executeHistoryQuery(criteria, page, size);

        List<ProviderPayoutResponse> content = result.records()
                .stream()
                .map(PayoutResponse::from)
                .map(PayoutResponse::toProviderView)
                .toList();

        long totalElements = result.statusSummaries()
                .stream()
                .mapToLong(StatusSummary::count)
                .reduce(0L, Math::addExact);

        ProviderPayoutHistoryResponse.Summary summary =
                calculateSummary(result.statusSummaries());

        long pageCount = totalElements / size
                + (totalElements % size == 0 ? 0 : 1);

        int totalPages = Math.toIntExact(pageCount);

        return new ProviderPayoutHistoryResponse(
                Payout.SUPPORTED_CURRENCY,
                summary,
                content,
                page,
                size,
                totalElements,
                totalPages);
    }

    /**
     * Applies ownership and currency restrictions to every query.
     */
    private static Criteria buildCriteria(
            String providerId,
            String search,
            PayoutStatus status,
            Instant from,
            Instant to) {

        List<Criteria> conditions = new ArrayList<>();

        conditions.add(
                Criteria.where("providerId").is(providerId));

        conditions.add(
                Criteria.where("currency")
                        .is(Payout.SUPPORTED_CURRENCY));

        if (search != null && !search.isBlank()) {
            String literalSearch = Pattern.quote(search.trim());

            // MongoDB regex matching requires a string input.
            // Convert both BSON ObjectId and string IDs for reference search.
            conditions.add(Criteria.expr(() ->
                    new Document("$regexMatch",
                            new Document("input",
                                    new Document("$toString", "$_id"))
                                    .append("regex", literalSearch)
                                    .append("options", "i"))));
        }

        if (status != null) {
            conditions.add(
                    Criteria.where("status").is(status));
        }

        if (from != null || to != null) {
            Criteria dateCriteria = Criteria.where("createdAt");

            if (from != null) {
                dateCriteria.gte(from);
            }

            if (to != null) {
                dateCriteria.lt(to);
            }

            conditions.add(dateCriteria);
        }

        return new Criteria().andOperator(
                conditions.toArray(new Criteria[0]));
    }

    /**
     * Retrieves page records and status summaries from the same
     * filtered aggregation input.
     *
     * Only provider-visible fields are included in the page facet.
     * Financial summaries are calculated before pagination.
     */
    private HistoryFacet executeHistoryQuery(
            Criteria criteria,
            int page,
            int size) {

        FacetOperation facet = Aggregation.facet(
                Aggregation.skip((long) page * size),
                Aggregation.limit(size))
                .as("records")
                .and(
                        Aggregation.group("status")
                                .count().as("count")
                                .sum("amount").as("totalAmount"),
                        Aggregation.project("count", "totalAmount")
                                .and("_id").as("status")
                                .andExclude("_id"))
                .as("statusSummaries");

        Aggregation aggregation = Aggregation.newAggregation(
                Payout.class,
                Aggregation.match(criteria),
                Aggregation.sort(Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id"))),
                Aggregation.project(
                        "id",
                        "requestKey",
                        "providerId",
                        "currency",
                        "amount",
                        "status",
                        "createdAt",
                        "updatedAt",
                        "paidAt"),
                facet);

        HistoryFacet result = mongoTemplate
                .aggregate(
                        aggregation,
                        mongoTemplate.getCollectionName(Payout.class),
                        HistoryFacet.class)
                .getUniqueMappedResult();

        if (result == null) {
            return new HistoryFacet(List.of(), List.of());
        }

        if (result.records() == null
                || result.statusSummaries() == null) {

            throw new IllegalStateException(
                    "Invalid payout history aggregation result");
        }

        return result;
    }

    /**
     * Converts grouped MongoDB results into the provider-facing
     * financial summary without using floating-point arithmetic.
     */
    private static ProviderPayoutHistoryResponse.Summary calculateSummary(
            List<StatusSummary> results) {

        BigDecimal totalPaidAmount = new BigDecimal("0.00");

        long pendingCount = 0;
        long processingCount = 0;
        long failedCount = 0;

        for (StatusSummary result : results) {
            if (result.status() == null || result.count() < 0) {
                throw new IllegalStateException(
                        "Invalid payout summary data");
            }

            switch (result.status()) {
                case PENDING ->
                    pendingCount = result.count();

                case PROCESSING ->
                    processingCount = result.count();

                case FAILED ->
                    failedCount = result.count();

                case PAID ->
                    totalPaidAmount = requireValidTotal(
                            result.totalAmount());
            }
        }

        return new ProviderPayoutHistoryResponse.Summary(
                totalPaidAmount,
                pendingCount,
                processingCount,
                failedCount);
    }

    private String resolveFinancialProviderId(
            String authenticatedUserId) {

        if (authenticatedUserId == null
                || authenticatedUserId.isBlank()) {

            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required");
        }

        String userId = authenticatedUserId.trim();

        providerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PROVIDER_PROFILE_NOT_FOUND",
                        "Provider profile not found"));

        return userId;
    }

    private static void validateFilters(
            String search,
            Instant from,
            Instant to,
            int page,
            int size) {

        if (page < 0) {
            throw invalidFilter(
                    "Page number must not be negative");
        }

        if (size < 1 || size > PayoutService.MAX_PAGE_SIZE) {
            throw invalidFilter(
                    "Page size must be between 1 and "
                            + PayoutService.MAX_PAGE_SIZE);
        }

        if ((long) page * size > MAX_PAGE_OFFSET) {
            throw invalidFilter(
                    "Pagination offset must not exceed "
                            + MAX_PAGE_OFFSET);
        }

        if (search != null
                && search.length() > MAX_SEARCH_LENGTH) {

            throw invalidFilter(
                    "Search must not exceed "
                            + MAX_SEARCH_LENGTH + " characters");
        }

        if (from != null && to != null && !from.isBefore(to)) {
            throw invalidFilter(
                    "The start date must be before the end date");
        }
    }

    private static BigDecimal requireValidTotal(BigDecimal amount) {

        if (amount == null
                || amount.signum() < 0
                || amount.stripTrailingZeros().scale() > 2) {

            throw new IllegalStateException(
                    "Invalid payout summary amount");
        }

        return amount.setScale(2);
    }

    private static ApiException invalidFilter(String message) {

        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_PAYOUT_HISTORY_FILTER",
                message);
    }

    /**
     * Internal result of the single history aggregation.
     */
    private record HistoryFacet(
            List<Payout> records,
            List<StatusSummary> statusSummaries) {
    }

    /**
     * Internal MongoDB aggregation projection.
     */
    private record StatusSummary(
            PayoutStatus status,
            long count,
            BigDecimal totalAmount) {
    }
}