package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;

/**
 * Provides bounded, read-only payout reports for authorized administrative
 * consumers.
 *
 * <p>
 * Reports include payout requests created within the requested interval.
 * Current persisted statuses are returned without modifying financial records.
 * </p>
 */
@Service
public class AdminPayoutReportService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final long MAX_PAGE_OFFSET = 100_000L;


    private final MongoTemplate mongoTemplate;

    public AdminPayoutReportService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = Objects.requireNonNull(
                mongoTemplate, "MongoTemplate is required");
    }

    /**
     * Returns validated payout report rows for an inclusive-start,
     * exclusive-end creation interval.
     *
     * <p>
     * Callers must enforce finance administrator authorization.
     * </p>
     */
    public Page<AdminPayoutReportRow> getReport(
            Instant from,
            Instant to,
            int page,
            int size) {

        Query filterQuery = PayoutReportingQuery.filter(from, to);
        validatePagination(page, size);

        long total = mongoTemplate.count(
                filterQuery, Payout.class);

        Pageable pageable = PageRequest.of(
                page, size, PayoutReportingQuery.sort());

        Query pagedQuery = Query.of(filterQuery)
                .with(pageable);

        List<AdminPayoutReportRow> rows = mongoTemplate
                .find(pagedQuery, Payout.class)
                .stream()
                .map(AdminPayoutReportRow::from)
                .toList();

        return new PageImpl<>(rows, pageable, total);
    }

    private static void validatePagination(int page, int size) {

        if (page < 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "Page must not be negative");
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "Page size must be between 1 and 100");
        }

        if ((long) page * size > MAX_PAGE_OFFSET) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "Requested page exceeds the reporting offset limit");
        }
    }
}