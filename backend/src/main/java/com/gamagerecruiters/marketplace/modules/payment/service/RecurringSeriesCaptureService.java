package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway.VerifiedCheckoutPayment;

/**
 * Applies a verified series capture within the caller's MongoDB transaction.
 *
 * Gateway references belong exclusively to the series aggregate.
 * Visit payments preserve their original financial allocations.
 *
 * This internal service must not be exposed until series refund,
 * earnings and reconciliation integration is complete.
 */
@Service
public class RecurringSeriesCaptureService {

    private final MongoTemplate mongoTemplate;
    private final BookingPaymentConfirmationService confirmationService;
    private final boolean bookingConfirmationEnabled;

    public RecurringSeriesCaptureService(
            MongoTemplate mongoTemplate,
            BookingPaymentConfirmationService confirmationService,
            @Value("${app.payment.booking-confirmation.enabled:false}")
            boolean bookingConfirmationEnabled) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
        this.confirmationService =
                Objects.requireNonNull(confirmationService);
        this.bookingConfirmationEnabled = bookingConfirmationEnabled;
    }

    boolean captureWithinTransaction(VerifiedCheckoutPayment verified) {

        return captureWithinTransaction(verified, false);
    }

    boolean captureWithinTransaction(VerifiedCheckoutPayment verified, boolean terminalRefund) {
        return captureWithinTransaction(verified, terminalRefund, null);
    }

    boolean captureWithinTransaction(
            VerifiedCheckoutPayment verified,
            boolean terminalRefund,
            RefundTransactionService refunds) {
        requireTransaction();
        validateVerifiedPayment(verified);

        RecurringSeriesPayment series = mongoTemplate.findById(
                verified.paymentId(), RecurringSeriesPayment.class);

        validateSeries(series, verified);

        rejectConflictingGatewayReferences(verified);

        if (series.status() == RecurringSeriesPayment.Status.CAPTURED) {

            if (!verified.paymentIntentId().equals(
                    series.gatewayPaymentIntentId())) {

                throw new IllegalStateException(
                        "Recurring PaymentIntent mismatch");
            }

            return false;
        }

        if (series.status() != RecurringSeriesPayment.Status.INITIATED) {
            throw new IllegalStateException(
                    "Recurring payment is not eligible for capture");
        }

        List<Payment> visits = new ArrayList<>();
        java.util.Set<String> refundVisitIds = new java.util.HashSet<>();

        long persistedVisitCount = mongoTemplate.count(
                Query.query(Criteria.where("recurringSeriesPaymentId")
                        .is(series.id())),
                Payment.class);

        if (persistedVisitCount != series.plan().allocations().size()) {
            throw new IllegalStateException(
                    "Recurring visit allocation count mismatch");
        }

        for (RecurringPaymentAllocation allocation
                : series.plan().allocations()) {

            Payment visit = mongoTemplate.findById(
                    BookingPaymentIdentity.recurringVisitPaymentId(allocation.bookingId(), series.plan().seriesId(), series.id()),
                    Payment.class);

            validateVisit(series, allocation, visit);
            if (terminalRefund) {
                confirmationService.requireTerminalUnpaidBookingForRefund(visit);
            } else if (refunds != null
                    && confirmationService.isTerminalUnpaidBooking(visit)) {
                refundVisitIds.add(visit.getId());
            }
            visits.add(visit);
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        if (now.isBefore(series.updatedAt())) {
            throw new IllegalStateException(
                    "Invalid recurring capture timestamp");
        }

        Query seriesQuery = Query.query(
                Criteria.where("_id").is(series.id())
                        .and("status").is(
                                RecurringSeriesPayment.Status.INITIATED)
                        .and("gatewayRef").is(verified.sessionId())
                        .and("gatewayPaymentIntentId").is(null)
                        .and("checkoutReservationToken").is(null)
                        .and("checkoutReservedAt").is(null)
                        .and("checkoutSubmissionStarted").is(null)
                        .and("paidAt").is(null)
                        .and("updatedAt").is(series.updatedAt()));

        Update seriesUpdate = new Update()
                .set("status", RecurringSeriesPayment.Status.CAPTURED)
                .set("gatewayPaymentIntentId", verified.paymentIntentId())
                .set("paidAt", now)
                .set("updatedAt", now);

        if (mongoTemplate.updateFirst(
                seriesQuery,
                seriesUpdate,
                RecurringSeriesPayment.class).getModifiedCount() != 1) {

            throw new IllegalStateException(
                    "Concurrent recurring capture detected");
        }

        for (Payment visit : visits) {

            captureVisit(series, visit, now, verified.paymentMethod());

            Payment captured = mongoTemplate.findById(
                    visit.getId(), Payment.class);

            if (captured == null
                    || captured.getStatus() != PaymentStatus.CAPTURED) {

                throw new IllegalStateException(
                        "Captured visit could not be restored");
            }

            if (refundVisitIds.contains(visit.getId())) {
                refunds.reserveRefund(
                        captured.getId(),
                        "expired-payment-refund:" + captured.getId(),
                        captured.getAmount());
            } else if (!terminalRefund) {
                try {
                    confirmationService.confirmVerifiedPayment(captured);
                } catch (com.gamagerecruiters.marketplace.common.exception.ResourceConflictException ex) {
                    if ("INVALID_STATUS_TRANSITION".equals(ex.getErrorCode())) {
                        throw new StripePaymentReconciliationTransactionService.BookingConfirmationRejectedException(ex);
                    }
                    throw ex;
                }
            }
        }

        return true;
    }

    private void requireTransaction() {

        if (!bookingConfirmationEnabled) {
            throw new IllegalStateException(
                    "Booking payment confirmation is disabled");
        }

        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(
                        mongoTemplate.getMongoDatabaseFactory())) {

            throw new IllegalStateException(
                    "Recurring capture requires a MongoDB transaction");
        }
    }

    private static void validateVerifiedPayment(
            VerifiedCheckoutPayment verified) {

        if (verified == null
                || verified.paymentId() == null
                || !verified.paymentId().matches(
                        "wp07-series-[0-9a-f-]{36}")
                || verified.sessionId() == null
                || !verified.sessionId().startsWith("cs_")
                || verified.paymentIntentId() == null
                || !verified.paymentIntentId().matches(
                        "pi_[A-Za-z0-9]+")
                || verified.amount() == null
                || verified.amount().signum() <= 0
                || !"LKR".equals(verified.currency())) {

            throw new IllegalArgumentException(
                    "Invalid verified recurring payment");
        }
    }

    private static void validateSeries(
            RecurringSeriesPayment series,
            VerifiedCheckoutPayment verified) {

        if (series == null
                || !verified.paymentId().equals(series.id())
                || !verified.sessionId().equals(series.gatewayRef())
                || !sameDecimal(series.totalAmount(), verified.amount())
                || !verified.currency().equals(series.currency())
                || series.checkoutReservationToken() != null
                || series.checkoutReservedAt() != null
                || series.checkoutSubmissionStarted() != null) {

            throw new IllegalStateException(
                    "Verified recurring payment identity mismatch");
        }
    }

    private void rejectConflictingGatewayReferences(
            VerifiedCheckoutPayment verified) {

        Criteria references = new Criteria().orOperator(
                Criteria.where("gatewayRef")
                        .is(verified.sessionId()),
                Criteria.where("gatewayPaymentIntentId")
                        .is(verified.paymentIntentId()));

        if (mongoTemplate.exists(
                Query.query(references), Payment.class)) {

            throw new IllegalStateException(
                    "Gateway reference belongs to an individual payment");
        }

        Query otherSeries = Query.query(
                new Criteria().andOperator(
                        Criteria.where("_id").ne(verified.paymentId()),
                        new Criteria().orOperator(
                                Criteria.where("gatewayRef")
                                        .is(verified.sessionId()),
                                Criteria.where("gatewayPaymentIntentId")
                                        .is(verified.paymentIntentId()))));

        if (mongoTemplate.exists(
                otherSeries, RecurringSeriesPayment.class)) {

            throw new IllegalStateException(
                    "Gateway reference belongs to another series");
        }
    }

    static void validateVisit(
            RecurringSeriesPayment series,
            RecurringPaymentAllocation allocation,
            Payment visit) {

        if (visit == null
                || !series.id().equals(
                        visit.getRecurringSeriesPaymentId())
                || !allocation.bookingId().equals(visit.getBookingId())
                || !allocation.customerId().equals(visit.getCustomerId())
                || !Objects.equals(
                        allocation.categoryId(), visit.getCategoryId())
                || !allocation.currency().equals(visit.getCurrency())
                || !sameDecimal(allocation.amount(), visit.getAmount())
                || !sameDecimal(
                        allocation.commissionRate(),
                        visit.getCommissionRate())
                || !sameDecimal(
                        allocation.commissionAmount(),
                        visit.getCommissionAmount())
                || !sameDecimal(
                        BigDecimal.ZERO, visit.getRefundedAmount())
                || visit.getStatus() != PaymentStatus.INITIATED
                || visit.getGatewayRef() != null
                || visit.getGatewayPaymentIntentId() != null
                || visit.getPaidAt() != null
                || visit.getCheckoutReservationToken() != null
                || visit.getCheckoutReservedAt() != null
                || visit.getCheckoutSubmissionStarted() != null
                || visit.getRefundReservationToken() != null
                || visit.getRefundReservedAt() != null) {

            throw new IllegalStateException(
                    "Recurring visit financial allocation mismatch");
        }
    }

    private void captureVisit(
            RecurringSeriesPayment series,
            Payment visit,
            Instant now,
            String paymentMethod) {

        Query query = Query.query(
                Criteria.where("_id").is(visit.getId())
                        .and("recurringSeriesPaymentId").is(series.id())
                        .and("bookingId").is(visit.getBookingId())
                        .and("customerId").is(visit.getCustomerId())
                        .and("categoryId").is(visit.getCategoryId())
                        .and("status").is(PaymentStatus.INITIATED)
                        .and("amount").is(visit.getAmount())
                        .and("currency").is(visit.getCurrency())
                        .and("commissionRate").is(
                                visit.getCommissionRate())
                        .and("commissionAmount").is(
                                visit.getCommissionAmount())
                        .and("refundedAmount").is(
                                visit.getRefundedAmount())
                        .and("gatewayRef").is(null)
                        .and("gatewayPaymentIntentId").is(null)
                        .and("paidAt").is(null)
                        .and("checkoutReservationToken").is(null)
                        .and("checkoutReservedAt").is(null)
                        .and("checkoutSubmissionStarted").is(null)
                        .and("refundReservationToken").is(null)
                        .and("refundReservedAt").is(null)
                        .and("updatedAt").is(visit.getUpdatedAt()));

        Update update = new Update()
                .set("status", PaymentStatus.CAPTURED)
                .set("receiptReference", "RCT-" + visit.getId())
                .set("paidAt", now)
                .set("updatedAt", now);

        if (paymentMethod != null) {
            update.set("paymentMethod", paymentMethod);
        }

        if (mongoTemplate.updateFirst(
                query, update, Payment.class).getModifiedCount() != 1) {

            throw new IllegalStateException(
                    "Concurrent recurring visit capture detected");
        }
    }

    private static boolean sameDecimal(
            BigDecimal first, BigDecimal second) {

        return first != null
                && second != null
                && first.compareTo(second) == 0;
    }
}
