package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.Objects;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundPageResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminRefundResponse;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;

/**
 * Provides bounded, read-only administrative refund retrieval.
 *
 * Administrative authorization is enforced at the API boundary.
 * This service never executes refunds or modifies financial state.
 */
@Service
public class AdminRefundRetrievalService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final long MAX_PAGE_OFFSET = 100_000L;

    private final MongoTemplate mongoTemplate;
    private final RefundOperationRepository refundRepository;

    public AdminRefundRetrievalService(
            MongoTemplate mongoTemplate,
            RefundOperationRepository refundRepository) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
        this.refundRepository = Objects.requireNonNull(refundRepository);
    }

    /**
     * Retrieves refund operations with optional status filtering
     * and deterministic server-side pagination.
     */
    public AdminRefundPageResponse getRefunds(
            RefundStatus status,
            String search,
            Instant from,
            Instant to,
            int page,
            int size) {

        validatePagination(page, size);
        validateFilters(search, from, to);

        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")));

        Query query = new Query();

        if (status != null) {
            query.addCriteria(
                    Criteria.where("status").is(status));
        }

        if (search != null && !search.isBlank()) {
            String reference = search.trim();

            query.addCriteria(new Criteria().orOperator(
                    Criteria.where("id").is(reference),
                    Criteria.where("bookingId").is(reference),
                    Criteria.where("paymentId").is(reference)));
        }

        if (from != null || to != null) {
            Criteria dates = Criteria.where("createdAt");

            if (from != null) {
                dates.gte(from);
            }

            if (to != null) {
                dates.lt(to);
            }

            query.addCriteria(dates);
        }

        Query countQuery = Query.of(query);

        query.with(pageable);

        var refunds = mongoTemplate.find(
                query,
                RefundOperation.class);

        refunds.forEach(this::validateRefund);

        Page<RefundOperation> result = PageableExecutionUtils.getPage(
                refunds,
                pageable,
                () -> mongoTemplate.count(
                        countQuery,
                        RefundOperation.class));

        var summary = new AdminRefundPageResponse.RefundSummary(
                countByStatus(RefundStatus.PROCESSING),
                countByStatus(RefundStatus.SUCCEEDED),
                countByStatus(RefundStatus.FAILED),
                countByStatus(RefundStatus.PENDING),
                countByStatus(RefundStatus.REQUIRES_RECONCILIATION));

        return AdminRefundPageResponse.from(result, summary);
    }

    /**
     * Retrieves an individual persisted refund operation.
     */
    public AdminRefundResponse getRefundDetails(String refundId) {

        if (refundId == null || refundId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_ID",
                    "Refund ID is required");
        }

        RefundOperation refund = refundRepository
                .findById(refundId.trim())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "REFUND_NOT_FOUND",
                        "Refund operation not found"));

        validateRefund(refund);

        return AdminRefundResponse.from(refund);
    }

    /**
     * Rejects invalid persisted records rather than presenting
     * incomplete or misleading financial information.
     */
    private void validateRefund(RefundOperation refund) {

        if (refund == null
                || isBlank(refund.getId())
                || isBlank(refund.getPaymentId())
                || isBlank(refund.getBookingId())
                || isBlank(refund.getCurrency())
                || refund.getAmount() == null
                || refund.getAmount().signum() <= 0
                || refund.getAmount().scale() > 2
                || refund.getStatus() == null
                || refund.getCreatedAt() == null
                || refund.getUpdatedAt() == null
                || (refund.getStatus() == RefundStatus.SUCCEEDED
                        && refund.getCompletedAt() == null)) {

            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REFUND_DATA_INCONSISTENT",
                    "Refund information is temporarily unavailable");
        }
    }

    private long countByStatus(RefundStatus status) {

        return mongoTemplate.count(
                Query.query(Criteria.where("status").is(status)),
                RefundOperation.class);
    }

    private static void validateFilters(
            String search,
            Instant from,
            Instant to) {

        if (search != null && search.length() > 128) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_SEARCH",
                    "Search reference must not exceed 128 characters");
        }

        if (from != null && to != null && !from.isBefore(to)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REPORTING_INTERVAL",
                    "Start date must precede end date");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void validatePagination(int page, int size) {

        if (page < 0
                || size < 1
                || size > MAX_PAGE_SIZE
                || (long) page * size > MAX_PAGE_OFFSET) {

            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PAGINATION",
                    "Page must be non-negative, size must be between 1 and 100, "
                            + "and offset must not exceed 100000");
        }
    }
}