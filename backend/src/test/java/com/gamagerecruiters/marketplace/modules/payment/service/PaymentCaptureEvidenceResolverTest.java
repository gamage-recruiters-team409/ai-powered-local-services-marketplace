package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;

class PaymentCaptureEvidenceResolverTest {

    private static final Instant PAID_AT =
            Instant.parse("2026-12-03T03:00:00Z");

    private static final String INTENT = "pi_verifiedseries";

    private MongoTemplate mongoTemplate;
    private PaymentCaptureEvidenceResolver resolver;
    private RecurringSeriesPayment parent;
    private Payment visit;

    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);
        resolver = new PaymentCaptureEvidenceResolver(mongoTemplate);

        Instant accepted = PAID_AT.minusSeconds(60);
        Instant due = accepted.plusSeconds(86400);

        var allocation = new RecurringPaymentAllocation(
                "booking-1",
                "customer-1",
                "provider-1",
                "category-1",
                new BigDecimal("5000.00"),
                "LKR",
                new BigDecimal("0.10"),
                new BigDecimal("500.00"),
                accepted.minusSeconds(60),
                accepted,
                due);

        var plan = new RecurringPaymentPlan(
                "series-1",
                "customer-1",
                "LKR",
                due,
                List.of(allocation));

        parent = new RecurringSeriesPayment(
                RecurringSeriesPayment.initialPaymentId("series-1"),
                plan,
                RecurringSeriesPayment.Status.CAPTURED,
                "cs_test_verifiedseries",
                INTENT,
                null,
                null,
                null,
                accepted,
                PAID_AT,
                PAID_AT);

        visit = payment();
        visit.setRecurringSeriesPaymentId(parent.id());
    }

    private Payment payment() {

        Payment payment = new Payment();

        payment.setId(
                BookingPaymentIdentity.initialPaymentId("booking-1"));

        payment.setBookingId("booking-1");
        payment.setCustomerId("customer-1");
        payment.setCategoryId("category-1");
        payment.setCurrency("LKR");
        payment.setAmount(new BigDecimal("5000.00"));
        payment.setCommissionRate(new BigDecimal("0.10"));
        payment.setCommissionAmount(new BigDecimal("500.00"));
        payment.setRefundedAmount(new BigDecimal("0.00"));
        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setPaidAt(PAID_AT);

        return payment;
    }

    private void stubParent() {

        when(mongoTemplate.findById(
                parent.id(), RecurringSeriesPayment.class))
                .thenReturn(parent);
    }

    @Test
    void resolvesExistingIndividualPaymentWithoutParentLookup() {

        Payment individual = payment();
        individual.setGatewayPaymentIntentId("pi_individual");

        assertEquals(
                "pi_individual",
                resolver.resolvePaymentIntent(individual));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsIndividualPaymentWithoutGatewayEvidence() {

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(payment()));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void resolvesCapturedSeriesPaymentIntent() {

        stubParent();

        assertEquals(INTENT, resolver.resolvePaymentIntent(visit));

        assertNull(visit.getGatewayPaymentIntentId());
        assertNull(visit.getGatewayRef());
    }

    @Test
    void resolvesPartiallyRefundedVisit() {

        stubParent();

        visit.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        visit.setRefundedAmount(new BigDecimal("1500.00"));

        assertEquals(INTENT, resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsMissingCaptureTimestamp() {

        visit.setPaidAt(null);

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsMissingParent() {

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsUncapturedParent() {

        var initiated = RecurringSeriesPayment.initiate(
                parent.plan(), parent.createdAt());

        when(mongoTemplate.findById(
                parent.id(), RecurringSeriesPayment.class))
                .thenReturn(initiated);

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsVisitOwningPaymentIntent() {

        visit.setGatewayPaymentIntentId(INTENT);

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsVisitOwningCheckoutSession() {

        visit.setGatewayRef("cs_test_duplicate");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsDifferentCustomer() {

        stubParent();
        visit.setCustomerId("customer-2");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsDifferentBooking() {

        stubParent();
        visit.setBookingId("booking-2");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsDifferentPaymentIdentity() {

        stubParent();
        visit.setId("unexpected-payment");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsDifferentCategory() {

        stubParent();
        visit.setCategoryId("category-2");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsDifferentCurrency() {

        stubParent();
        visit.setCurrency("USD");

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsModifiedAmount() {

        stubParent();
        visit.setAmount(new BigDecimal("6000.00"));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsModifiedCommissionRate() {

        stubParent();
        visit.setCommissionRate(new BigDecimal("0.20"));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsModifiedCommissionAmount() {

        stubParent();
        visit.setCommissionAmount(new BigDecimal("600.00"));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsDifferentCaptureTimestamp() {

        stubParent();
        visit.setPaidAt(PAID_AT.plusSeconds(1));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void rejectsRefundBalanceAboveAllocation() {

        stubParent();
        visit.setRefundedAmount(new BigDecimal("5000.01"));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolvePaymentIntent(visit));
    }

    @Test
    void acceptsFullyRefundedAllocationEvidence() {

        stubParent();
        visit.setStatus(PaymentStatus.REFUNDED);
        visit.setRefundedAmount(new BigDecimal("5000.00"));

        assertEquals(INTENT, resolver.resolvePaymentIntent(visit));
    }
}
