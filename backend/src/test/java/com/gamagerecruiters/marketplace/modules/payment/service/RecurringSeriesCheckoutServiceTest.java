package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.modules.payment.config.StripeCheckoutRedirectPolicy;
import com.gamagerecruiters.marketplace.modules.payment.config.StripeGatewayProperties;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;

class RecurringSeriesCheckoutServiceTest {

    private static final String SERIES_ID = "series-1";
    private static final String CUSTOMER_ID = "customer-1";
    private static final String SESSION_ID = "cs_test_series";

    private static final String SUCCESS_URL =
            "https://example.test/payment/success";

    private static final String CANCEL_URL =
            "https://example.test/payment/cancel";

    private RecurringSeriesPaymentPersistenceService persistence;
    private RecurringSeriesCheckoutReservationService reservations;
    private RecurringPaymentPlanService plans;
    private PaymentCheckoutGateway gateway;
    private StripeGatewayProperties properties;

    private RecurringSeriesCheckoutService service;

    private RecurringSeriesPayment payment;
    private RecurringPaymentPlan plan;
    private String token;
    private Instant now;

    @BeforeEach
    void setUp() {

        persistence = mock(
                RecurringSeriesPaymentPersistenceService.class);

        reservations = mock(
                RecurringSeriesCheckoutReservationService.class);

        plans = mock(RecurringPaymentPlanService.class);

        gateway = mock(PaymentCheckoutGateway.class);

        properties = mock(StripeGatewayProperties.class);

        StripeCheckoutRedirectPolicy redirects = mock(
                StripeCheckoutRedirectPolicy.class,
                RETURNS_DEEP_STUBS);

        when(properties.isEnabled()).thenReturn(true);

        when(redirects.getConfiguredRedirects().successUrl())
                .thenReturn(SUCCESS_URL);

        when(redirects.getConfiguredRedirects().cancelUrl())
                .thenReturn(CANCEL_URL);

        service = new RecurringSeriesCheckoutService(
                persistence,
                reservations,
                plans,
                gateway,
                redirects,
                properties);

        now = Instant.now();

        token = UUID.randomUUID().toString();

        plan = buildPlan(now.minusSeconds(60), "5000.00");

        payment = RecurringSeriesPayment.initiate(plan, now);

        when(reservations.findById(payment.id()))
                .thenReturn(payment);

        when(plans.buildPlan(SERIES_ID, CUSTOMER_ID))
                .thenReturn(plan);
    }

    @Test
    void rejectsDisabledGatewayBeforePersistence() {

        when(properties.isEnabled()).thenReturn(false);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verifyNoInteractions(
                persistence, reservations, plans, gateway);
    }

    @Test
    void rejectsBlankSeriesIdentifier() {

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(" ", CUSTOMER_ID));

        verifyNoInteractions(
                persistence, reservations, plans, gateway);
    }

    @Test
    void rejectsBlankCustomerIdentifier() {

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(SERIES_ID, " "));

        verifyNoInteractions(
                persistence, reservations, plans, gateway);
    }

    @Test
    void rejectsAnotherCustomerBeforeGatewayAccess() {

        assertThrows(AccessDeniedException.class,
                () -> service.checkout(SERIES_ID, "other-customer"));

        verifyNoInteractions(persistence, plans, gateway);

        verify(reservations, never()).tryReserve(anyString());
    }

    @Test
    void rejectsChangedFinancialPlanBeforeReservation() {

        when(plans.buildPlan(SERIES_ID, CUSTOMER_ID))
                .thenReturn(buildPlan(
                        now.minusSeconds(60), "6000.00"));

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(reservations, never()).tryReserve(anyString());

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsExpiredPaymentBeforeGatewayAccess() {

        Instant accepted = now.minusSeconds(90000);

        RecurringSeriesPayment expired =
                RecurringSeriesPayment.initiate(
                        buildPlan(accepted, "5000.00"),
                        accepted.plusSeconds(10));

        when(reservations.findById(payment.id()))
                .thenReturn(expired);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verifyNoInteractions(gateway, plans);

        verify(reservations, never()).tryReserve(anyString());
    }

    @Test
    void preventsSubmissionWhenReservationIsNotAcquired() {

        when(reservations.tryReserve(payment.id()))
                .thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verifyNoInteractions(gateway);

        verify(reservations, never())
                .markSubmissionStarted(anyString(), anyString());
    }

    @Test
    void createsInitialSeriesWhenNoAttemptExists() {

        when(reservations.findById(payment.id()))
                .thenReturn(null);

        when(persistence.createInitialPayment(
                SERIES_ID, CUSTOMER_ID))
                .thenReturn(payment);

        when(reservations.tryReserve(payment.id()))
                .thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(persistence).createInitialPayment(
                SERIES_ID, CUSTOMER_ID);

        verifyNoInteractions(gateway);
    }

    @Test
    void releasesReservationWhenRevalidationFails() {

        RecurringSeriesPayment reserved =
                reservedPayment(false, now);

        when(reservations.findById(payment.id()))
                .thenReturn(payment, reserved);

        when(reservations.tryReserve(payment.id()))
                .thenReturn(token);

        when(plans.buildPlan(SERIES_ID, CUSTOMER_ID))
                .thenReturn(
                        plan,
                        buildPlan(
                                now.minusSeconds(60), "6000.00"));

        when(reservations.releaseUnsubmittedReservation(
                payment.id(), token))
                .thenReturn(true);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(reservations)
                .releaseUnsubmittedReservation(payment.id(), token);

        verifyNoInteractions(gateway);
    }

    @Test
    void preventsGatewayCallWhenSubmissionMarkerFails() {

        when(reservations.findById(payment.id()))
                .thenReturn(
                        payment,
                        reservedPayment(false, now));

        when(reservations.tryReserve(payment.id()))
                .thenReturn(token);

        when(reservations.markSubmissionStarted(
                payment.id(), token))
                .thenReturn(false);

        when(reservations.releaseUnsubmittedReservation(
                payment.id(), token))
                .thenReturn(true);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verifyNoInteractions(gateway);

        verify(reservations)
                .releaseUnsubmittedReservation(payment.id(), token);
    }

    @Test
    void retainsReservationAfterAmbiguousGatewayFailure() {

        when(reservations.findById(payment.id()))
                .thenReturn(
                        payment,
                        reservedPayment(false, now));

        when(reservations.tryReserve(payment.id()))
                .thenReturn(token);

        when(reservations.markSubmissionStarted(
                payment.id(), token))
                .thenReturn(true);

        when(gateway.createCheckoutSession(
                payment.id(),
                plan.totalAmount(),
                "LKR",
                SUCCESS_URL,
                CANCEL_URL))
                .thenThrow(new IllegalStateException(
                        "Ambiguous gateway timeout"));

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(gateway).createCheckoutSession(
                payment.id(),
                new BigDecimal("15000.00"),
                "LKR",
                SUCCESS_URL,
                CANCEL_URL);

        verify(reservations, never())
                .releaseUnsubmittedReservation(
                        anyString(), anyString());

        verify(reservations, never())
                .attachSession(anyString(), anyString(), anyString());
    }

    @Test
    void retainsSubmittedReservationWhenRecoveryFindsNothing() {

        when(reservations.findById(payment.id()))
                .thenReturn(reservedPayment(true, now));

        when(gateway.findCheckoutSession(
                payment.id(),
                plan.totalAmount(),
                "LKR",
                now))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(reservations, never())
                .releaseUnsubmittedReservation(
                        anyString(), anyString());

        verify(gateway, never()).createCheckoutSession(
                anyString(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    void retainsFreshUnsubmittedReservation() {

        when(reservations.findById(payment.id()))
                .thenReturn(reservedPayment(false, now));

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(reservations, never())
                .releaseUnsubmittedReservation(
                        anyString(), anyString());

        verifyNoInteractions(gateway);
    }

    @Test
    void releasesStaleUnsubmittedReservationWithoutResubmission() {

        Instant stale = now.minusSeconds(600);

        RecurringSeriesPayment stalePayment =
                new RecurringSeriesPayment(
                        payment.id(),
                        plan,
                        RecurringSeriesPayment.Status.INITIATED,
                        null,
                        null,
                        token,
                        stale,
                        false,
                        stale,
                        now,
                        null);

        when(reservations.findById(payment.id()))
                .thenReturn(stalePayment);

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verify(reservations)
                .releaseUnsubmittedReservation(payment.id(), token);

        verifyNoInteractions(gateway);
    }

    @Test
    void reusesExistingOpenSessionWithoutNewCharge() {

        when(reservations.findById(payment.id()))
                .thenReturn(attachedPayment());

        when(gateway.retrieveCheckoutSession(
                SESSION_ID,
                payment.id(),
                plan.totalAmount(),
                "LKR"))
                .thenReturn(new PaymentCheckoutGateway
                        .RecoveredCheckoutSession(
                                SESSION_ID,
                                "https://checkout.stripe.com/test",
                                "open",
                                "unpaid"));

        var result = service.checkout(SERIES_ID, CUSTOMER_ID);

        assertEquals(payment.id(), result.paymentId());

        assertEquals(
                CustomerCheckoutService.CheckoutState.CHECKOUT_READY,
                result.state());

        assertEquals(
                "https://checkout.stripe.com/test",
                result.checkoutUrl());

        verify(gateway, never()).createCheckoutSession(
                anyString(), any(), anyString(),
                anyString(), anyString());

        verifyNoInteractions(persistence);
    }

    @Test
    void completedSessionReturnsPendingWithoutActionableUrl() {

        when(reservations.findById(payment.id()))
                .thenReturn(attachedPayment());

        when(gateway.retrieveCheckoutSession(
                SESSION_ID,
                payment.id(),
                plan.totalAmount(),
                "LKR"))
                .thenReturn(new PaymentCheckoutGateway
                        .RecoveredCheckoutSession(
                                SESSION_ID,
                                null,
                                "complete",
                                "paid"));

        var result = service.checkout(SERIES_ID, CUSTOMER_ID);

        assertEquals(
                CustomerCheckoutService.CheckoutState
                        .PAYMENT_VERIFICATION_PENDING,
                result.state());

        assertNull(result.checkoutUrl());

        verifyNoInteractions(plans, persistence);
    }

    @Test
    void rejectsMismatchedRetrievedSession() {

        when(reservations.findById(payment.id()))
                .thenReturn(attachedPayment());

        when(gateway.retrieveCheckoutSession(
                SESSION_ID,
                payment.id(),
                plan.totalAmount(),
                "LKR"))
                .thenReturn(new PaymentCheckoutGateway
                        .RecoveredCheckoutSession(
                                "cs_test_other",
                                "https://checkout.stripe.com/test",
                                "open",
                                "unpaid"));

        assertThrows(IllegalStateException.class,
                () -> service.checkout(SERIES_ID, CUSTOMER_ID));

        verifyNoInteractions(plans, persistence);
    }

    @Test
    void recoversSubmittedSessionWithoutCreatingReplacement() {

        RecurringSeriesPayment submitted =
                reservedPayment(true, now);

        RecurringSeriesPayment attached =
                attachedPayment();

        when(reservations.findById(payment.id()))
                .thenReturn(submitted, attached, attached);

        var recovered = new PaymentCheckoutGateway
                .RecoveredCheckoutSession(
                        SESSION_ID,
                        "https://checkout.stripe.com/test",
                        "open",
                        "unpaid");

        when(gateway.findCheckoutSession(
                payment.id(),
                plan.totalAmount(),
                "LKR",
                now))
                .thenReturn(Optional.of(recovered));

        when(reservations.attachSession(
                payment.id(), token, SESSION_ID))
                .thenReturn(true);

        when(gateway.retrieveCheckoutSession(
                SESSION_ID,
                payment.id(),
                plan.totalAmount(),
                "LKR"))
                .thenReturn(recovered);

        var result = service.checkout(SERIES_ID, CUSTOMER_ID);

        assertEquals(
                CustomerCheckoutService.CheckoutState.CHECKOUT_READY,
                result.state());

        verify(reservations)
                .attachSession(payment.id(), token, SESSION_ID);

        verify(gateway, never()).createCheckoutSession(
                anyString(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    void createsSingleCheckoutForAllVisits() {

        RecurringSeriesPayment reserved =
                reservedPayment(false, now);

        RecurringSeriesPayment attached =
                attachedPayment();

        when(reservations.findById(payment.id()))
                .thenReturn(payment, reserved, attached);

        when(reservations.tryReserve(payment.id()))
                .thenReturn(token);

        when(reservations.markSubmissionStarted(
                payment.id(), token))
                .thenReturn(true);

        when(gateway.createCheckoutSession(
                payment.id(),
                plan.totalAmount(),
                "LKR",
                SUCCESS_URL,
                CANCEL_URL))
                .thenAnswer(invocation -> {

                    // Resolve the existing gateway response contract
                    // without introducing a new production DTO.
                    Class<?> responseType =
                            invocation.getMethod().getReturnType();

                    return mock(responseType, call -> {
                        return switch (call.getMethod().getName()) {
                            case "sessionId" -> SESSION_ID;
                            case "checkoutUrl" ->
                                    "https://checkout.stripe.com/test";
                            default ->
                                    RETURNS_DEFAULTS.answer(call);
                        };
                    });
                });

        when(reservations.attachSession(
                payment.id(), token, SESSION_ID))
                .thenReturn(true);

        var result = service.checkout(SERIES_ID, CUSTOMER_ID);

        assertEquals(payment.id(), result.paymentId());

        assertEquals(
                CustomerCheckoutService.CheckoutState.CHECKOUT_READY,
                result.state());

        assertEquals(
                "https://checkout.stripe.com/test",
                result.checkoutUrl());

        var order = inOrder(reservations, gateway);

        order.verify(reservations).tryReserve(payment.id());

        order.verify(reservations)
                .markSubmissionStarted(payment.id(), token);

        order.verify(gateway).createCheckoutSession(
                payment.id(),
                new BigDecimal("15000.00"),
                "LKR",
                SUCCESS_URL,
                CANCEL_URL);

        order.verify(reservations)
                .attachSession(payment.id(), token, SESSION_ID);

        verify(gateway, times(1)).createCheckoutSession(
                anyString(), any(), anyString(),
                anyString(), anyString());

        verify(reservations, never())
                .releaseUnsubmittedReservation(
                        anyString(), anyString());

        verifyNoInteractions(persistence);
    }

    private RecurringSeriesPayment reservedPayment(
            boolean submitted,
            Instant reservedAt) {

        return new RecurringSeriesPayment(
                payment.id(),
                plan,
                RecurringSeriesPayment.Status.INITIATED,
                null,
                null,
                token,
                reservedAt,
                submitted,
                payment.createdAt(),
                now,
                null);
    }

    private RecurringSeriesPayment attachedPayment() {

        return new RecurringSeriesPayment(
                payment.id(),
                plan,
                RecurringSeriesPayment.Status.INITIATED,
                SESSION_ID,
                null,
                null,
                null,
                null,
                payment.createdAt(),
                now,
                null);
    }

    private RecurringPaymentPlan buildPlan(
            Instant acceptedAt,
            String amountText) {

        BigDecimal amount = new BigDecimal(amountText);

        BigDecimal rate = new BigDecimal("0.10");

        BigDecimal commission = amount.multiply(rate)
                .setScale(2, java.math.RoundingMode.HALF_UP);

        Instant dueAt = acceptedAt.plusSeconds(86400);

        List<RecurringPaymentAllocation> allocations =
                java.util.stream.IntStream.rangeClosed(1, 3)
                        .mapToObj(number ->
                                new RecurringPaymentAllocation(
                                        "booking-" + number,
                                        CUSTOMER_ID,
                                        "provider-1",
                                        "category-1",
                                        amount,
                                        "LKR",
                                        rate,
                                        commission,
                                        acceptedAt.minusSeconds(60),
                                        acceptedAt,
                                        dueAt))
                        .toList();

        return new RecurringPaymentPlan(
                SERIES_ID,
                CUSTOMER_ID,
                "LKR",
                dueAt,
                allocations);
    }
}
