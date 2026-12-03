package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;

/**
 * Atomically persists an initial recurring series payment and its visit
 * allocations without submitting any external gateway request.
 *
 * Existing individual payment attempts are never adopted or overwritten.
 */
@Service
public class RecurringSeriesPaymentPersistenceService {

    private final MongoTemplate mongoTemplate;
    private final TransactionTemplate transactionTemplate;
    private final RecurringPaymentPlanService planService;

    public RecurringSeriesPaymentPersistenceService(
            MongoTemplate mongoTemplate,
            PlatformTransactionManager transactionManager,
            RecurringPaymentPlanService planService) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);

        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager));

        this.planService = Objects.requireNonNull(planService);
    }

    /**
     * Creates a new series payment using authoritative booking snapshots.
     *
     * The authenticated customer identifier must be supplied by the
     * trusted calling workflow, never accepted as a client-selected owner.
     */
    public RecurringSeriesPayment createInitialPayment(
            String seriesId,
            String customerId) {

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Series payment creation must own its transaction");
        }

        RecurringPaymentPlan plan =
                planService.buildPlan(seriesId, customerId);

        return Objects.requireNonNull(
                transactionTemplate.execute(status -> persistPlan(plan)));
    }

    private RecurringSeriesPayment persistPlan(
            RecurringPaymentPlan plan) {

        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Series payment persistence requires a transaction");
        }

        Instant now = Instant.now();

        RecurringSeriesPayment seriesPayment =
                RecurringSeriesPayment.initiate(plan, now);

        // Reject legacy and current attempts, regardless of their IDs.
        for (RecurringPaymentAllocation allocation : plan.allocations()) {

            Query existingPayment = Query.query(
                    Criteria.where("bookingId")
                            .is(allocation.bookingId()));

            if (mongoTemplate.exists(existingPayment, Payment.class)) {
                throw new IllegalStateException(
                        "A series visit already has a payment attempt");
            }
        }

        // Insert semantics prevent replacing an existing series.
        mongoTemplate.insert(seriesPayment);

        for (RecurringPaymentAllocation allocation : plan.allocations()) {

            Payment visitPayment = new Payment();

            // Shared deterministic identity also protects against
            // concurrent individual payment creation.
            visitPayment.setId(
                    BookingPaymentIdentity.initialPaymentId(
                            allocation.bookingId()));

            visitPayment.setBookingId(allocation.bookingId());
            visitPayment.setCustomerId(allocation.customerId());
            visitPayment.setCategoryId(allocation.categoryId());

            visitPayment.setRecurringSeriesPaymentId(
                    seriesPayment.id());

            visitPayment.setAmount(allocation.amount());
            visitPayment.setCurrency(allocation.currency());
            visitPayment.setCommissionRate(allocation.commissionRate());
            visitPayment.setCommissionAmount(
                    allocation.commissionAmount());

            visitPayment.setRefundedAmount(
                    new BigDecimal("0.00"));

            visitPayment.setStatus(PaymentStatus.INITIATED);
            visitPayment.setCreatedAt(now);
            visitPayment.setUpdatedAt(now);

            // Gateway references belong to the series aggregate.
            // No synthetic session or PaymentIntent IDs are assigned.
            mongoTemplate.insert(visitPayment);
        }

        // Do not commit a newly created payment beyond its deadline.
        if (Instant.now().isAfter(plan.paymentDueAt())) {
            throw new IllegalStateException(
                    "Series payment deadline elapsed during persistence");
        }

        return seriesPayment;
    }
}
