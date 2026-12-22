package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Shared query criteria for payout request reports and CSV exports.
 *
 * <p>
 * Reporting intervals use the payout creation timestamp with an
 * inclusive start and exclusive end. All persisted payout statuses
 * are included.
 * </p>
 */
final class PayoutReportingQuery {

    private static final String CURRENCY = "LKR";

    private static final Sort REPORT_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id"));

    private PayoutReportingQuery() {
    }

    /**
     * Creates a fresh, unpaginated filter for the requested interval.
     */
    static Query filter(Instant from, Instant to) {

        AdminReconciliationExportService.validateExportInterval(from, to);

        return Query.query(
                Criteria.where("currency").is(CURRENCY)
                        .and("createdAt").gte(from).lt(to));
    }

    /**
     * Provides deterministic ordering for paginated and exported records.
     */
    static Sort sort() {
        return REPORT_SORT;
    }
}