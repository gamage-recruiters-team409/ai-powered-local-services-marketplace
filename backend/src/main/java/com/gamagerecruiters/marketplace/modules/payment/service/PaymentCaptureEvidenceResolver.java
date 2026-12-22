package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Objects;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;

@Service
public class PaymentCaptureEvidenceResolver {

    private final MongoTemplate mongoTemplate;

    public PaymentCaptureEvidenceResolver(MongoTemplate mongoTemplate) {
        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
    }

    public String resolvePaymentIntent(Payment payment) {

        Objects.requireNonNull(payment, "Payment is required");

        if (payment.getPaidAt() == null) {
            throw new IllegalStateException(
                    "Verified payment capture is required");
        }

        String seriesId = payment.getRecurringSeriesPaymentId();

        if (seriesId == null) {
            return requireReference(payment.getGatewayPaymentIntentId());
        }

        if (payment.getGatewayPaymentIntentId() != null
                || payment.getGatewayRef() != null) {
            throw new IllegalStateException(
                    "Recurring visit must not own gateway references");
        }

        RecurringSeriesPayment parent =
                mongoTemplate.findById(
                        seriesId, RecurringSeriesPayment.class);

        if (parent == null
                || !seriesId.equals(parent.id())
                || parent.status() != RecurringSeriesPayment.Status.CAPTURED
                || !Objects.equals(parent.paidAt(), payment.getPaidAt())
                || !Objects.equals(
                        parent.plan().customerId(), payment.getCustomerId())
                || !Objects.equals(parent.currency(), payment.getCurrency())) {
            throw new IllegalStateException(
                    "Recurring payment capture evidence is invalid");
        }

        var allocation = parent.plan().allocations().stream()
                .filter(item -> item.bookingId().equals(payment.getBookingId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Recurring visit allocation not found"));

        if (!BookingPaymentIdentity.recurringVisitPaymentId(allocation.bookingId(), parent.plan().seriesId(), parent.id()).equals(payment.getId())
                || !Objects.equals(
                        allocation.customerId(), payment.getCustomerId())
                || !Objects.equals(
                        allocation.categoryId(), payment.getCategoryId())
                || !Objects.equals(
                        allocation.currency(), payment.getCurrency())
                || !sameMoney(allocation.amount(), payment.getAmount())
                || !sameMoney(
                        allocation.commissionRate(), payment.getCommissionRate())
                || !sameMoney(
                        allocation.commissionAmount(), payment.getCommissionAmount())) {
            throw new IllegalStateException(
                    "Recurring visit financial snapshot does not match");
        }

        if (payment.getRefundedAmount() == null
                || payment.getRefundedAmount().signum() < 0
                || payment.getRefundedAmount().compareTo(
                        allocation.amount()) > 0) {
            throw new IllegalStateException(
                    "Recurring visit refund balance is invalid");
        }

        return requireReference(parent.gatewayPaymentIntentId());
    }

    private static boolean sameMoney(BigDecimal expected, BigDecimal actual) {
        return expected != null
                && actual != null
                && expected.compareTo(actual) == 0;
    }

    private static String requireReference(String reference) {
        if (reference == null
                || reference.isBlank()
                || !reference.equals(reference.trim())) {
            throw new IllegalStateException(
                    "Verified gateway payment reference is required");
        }
        return reference;
    }
}
