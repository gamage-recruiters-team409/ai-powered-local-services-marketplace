package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPaymentSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecurringPaymentPlanServiceTest {

    private static final String SERIES = "series-1";
    private static final String CUSTOMER = "customer-1";

    private static final Instant ACCEPTED =
            Instant.parse("2026-12-01T08:00:00Z");

    private static final Instant DUE =
            ACCEPTED.plusSeconds(86400);

    private static final Instant NOW =
            ACCEPTED.plusSeconds(3600);

    private BookingFacade bookingFacade;
    private PaymentCheckoutGateway gateway;
    private RecurringPaymentPlanService service;

    @BeforeEach
    void setUp() {
        bookingFacade = mock(BookingFacade.class);
        gateway = mock(PaymentCheckoutGateway.class);

        service = serviceAt(NOW);
    }

    @Test
    void buildsPlanUsingActualCommissionCalculation() {
        stub(
                visit("booking-1", "5000", "0.10"),
                visit("booking-2", "7500", "0.15"),
                visit("booking-3", "2500", "0.20"));

        when(gateway.supportsCurrency("LKR")).thenReturn(true);

        var plan = service.buildPlan(SERIES, CUSTOMER);

        assertEquals(SERIES, plan.seriesId());
        assertEquals(CUSTOMER, plan.customerId());
        assertEquals("LKR", plan.currency());
        assertEquals(DUE, plan.paymentDueAt());
        assertEquals(3, plan.visitCount());

        assertEquals(money("15000.00"), plan.totalAmount());
        assertEquals(money("2125.00"), plan.totalCommissionAmount());
        assertEquals(money("12875.00"), plan.totalProviderAmount());

        assertEquals("booking-1", plan.allocations().get(0).bookingId());
        assertEquals("booking-2", plan.allocations().get(1).bookingId());
        assertEquals("provider-1", plan.allocations().get(0).providerId());
        assertEquals("category-1", plan.allocations().get(0).categoryId());
        assertEquals(ACCEPTED, plan.allocations().get(0).acceptedAt());
        assertEquals(ACCEPTED.minusSeconds(3600),
                plan.allocations().get(0).priceCapturedAt());

        verify(bookingFacade).getSeriesPaymentSnapshots(SERIES);
        verify(gateway).supportsCurrency("LKR");

        verifyNoMoreInteractions(bookingFacade, gateway);
    }

    @Test
    void preservesPerVisitCommissionRounding() {
        stub(
                visit("booking-1", "10.05", "0.10"),
                visit("booking-2", "10.05", "0.10"));

        when(gateway.supportsCurrency("LKR")).thenReturn(true);

        var plan = service.buildPlan(SERIES, CUSTOMER);

        assertEquals(money("20.10"), plan.totalAmount());
        assertEquals(money("2.02"), plan.totalCommissionAmount());
        assertEquals(money("18.08"), plan.totalProviderAmount());
    }

    @Test
    void supportsOneRemainingPayableVisit() {
        stub(visit("booking-1", "5000", "0.10"));

        when(gateway.supportsCurrency("LKR")).thenReturn(true);

        assertEquals(1, service.buildPlan(SERIES, CUSTOMER).visitCount());
    }

    @Test
    void rejectsBlankSeriesId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(" ", CUSTOMER));

        verifyNoInteractions(bookingFacade, gateway);
    }

    @Test
    void rejectsMissingCustomerId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, null));

        verifyNoInteractions(bookingFacade, gateway);
    }

    @Test
    void rejectsEmptySeriesSnapshots() {
        when(bookingFacade.getSeriesPaymentSnapshots(SERIES))
                .thenReturn(List.of());

        assertThrows(IllegalStateException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsMissingSeriesSnapshots() {
        when(bookingFacade.getSeriesPaymentSnapshots(SERIES))
                .thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsNullVisitSnapshot() {
        when(bookingFacade.getSeriesPaymentSnapshots(SERIES))
                .thenReturn(Arrays.asList(
                        visit("booking-1", "5000", "0.10"), null));

        assertThrows(IllegalStateException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void propagatesBookingFacadeAuthorizationFailure() {
        var denied = new AccessDeniedException("Access denied");

        when(bookingFacade.getSeriesPaymentSnapshots(SERIES))
                .thenThrow(denied);

        assertSame(denied, assertThrows(
                AccessDeniedException.class,
                () -> service.buildPlan(SERIES, CUSTOMER)));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsAnotherCustomersVisit() {
        stub(snapshot(
                "booking-1", "customer-2",
                BookingStatus.AWAITING_PAYMENT,
                "5000", "LKR", "0.10", DUE));

        assertThrows(AccessDeniedException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsMixedOwnershipAcrossVisits() {
        stub(
                visit("booking-1", "5000", "0.10"),
                snapshot(
                        "booking-2", "customer-2",
                        BookingStatus.AWAITING_PAYMENT,
                        "5000", "LKR", "0.10", DUE));

        assertThrows(AccessDeniedException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsNonPayableVisit() {
        stub(snapshot(
                "booking-1", CUSTOMER,
                BookingStatus.CONFIRMED,
                "5000", "LKR", "0.10", DUE));

        assertThrows(IllegalStateException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsDuplicateBookingIds() {
        var visit = visit("booking-1", "5000", "0.10");

        stub(visit, visit);

        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsInconsistentSeriesDeadlines() {
        stub(
                visit("booking-1", "5000", "0.10"),
                snapshot(
                        "booking-2", CUSTOMER,
                        BookingStatus.AWAITING_PAYMENT,
                        "5000", "LKR", "0.10",
                        DUE.plusSeconds(60)));

        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsExpiredInitiationDeadline() {
        stub(visit("booking-1", "5000", "0.10"));

        var expiredService = serviceAt(DUE.plusNanos(1));

        assertThrows(IllegalArgumentException.class,
                () -> expiredService.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void allowsExactAuthoritativeDeadline() {
        stub(visit("booking-1", "5000", "0.10"));

        when(gateway.supportsCurrency("LKR")).thenReturn(true);

        assertEquals(1, serviceAt(DUE)
                .buildPlan(SERIES, CUSTOMER).visitCount());
    }

    @Test
    void rejectsInitiationBeforeAcceptance() {
        stub(visit("booking-1", "5000", "0.10"));

        assertThrows(IllegalArgumentException.class,
                () -> serviceAt(ACCEPTED.minusNanos(1))
                        .buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsDeadlineElapsedDuringPlanPreparation() {
        stub(visit("booking-1", "5000", "0.10"));

        Clock clock = mock(Clock.class);

        when(clock.instant()).thenReturn(
                DUE.minusSeconds(1),
                DUE.plusSeconds(1));

        when(gateway.supportsCurrency("LKR")).thenReturn(true);

        var delayedService = new RecurringPaymentPlanService(
                bookingFacade,
                new PaymentCreationService(new CommissionCalculator()),
                gateway,
                clock);

        assertThrows(IllegalArgumentException.class,
                () -> delayedService.buildPlan(SERIES, CUSTOMER));

        verify(clock, times(2)).instant();
        verify(gateway).supportsCurrency("LKR");
        verifyNoMoreInteractions(gateway);
    }

    @Test
    void rejectsUnsupportedSnapshotCurrency() {
        stub(snapshot(
                "booking-1", CUSTOMER,
                BookingStatus.AWAITING_PAYMENT,
                "5000", "USD", "0.10", DUE));

        assertThrows(IllegalStateException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsUnsupportedGatewayCurrency() {
        stub(visit("booking-1", "5000", "0.10"));

        when(gateway.supportsCurrency("LKR")).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verify(gateway).supportsCurrency("LKR");
        verifyNoMoreInteractions(gateway);
    }

    @Test
    void rejectsInvalidTrustedCommissionRate() {
        stub(visit("booking-1", "5000", "1.01"));

        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsInvalidTrustedAmount() {
        stub(visit("booking-1", "5000.001", "0.10"));

        assertThrows(IllegalArgumentException.class,
                () -> service.buildPlan(SERIES, CUSTOMER));

        verifyNoInteractions(gateway);
    }

    private RecurringPaymentPlanService serviceAt(Instant instant) {
        return new RecurringPaymentPlanService(
                bookingFacade,
                new PaymentCreationService(new CommissionCalculator()),
                gateway,
                Clock.fixed(instant, ZoneOffset.UTC));
    }

    private void stub(BookingPaymentSnapshot... snapshots) {
        when(bookingFacade.getSeriesPaymentSnapshots(SERIES))
                .thenReturn(List.of(snapshots));
    }

    private BookingPaymentSnapshot visit(
            String bookingId, String amount, String rate) {

        return snapshot(
                bookingId, CUSTOMER,
                BookingStatus.AWAITING_PAYMENT,
                amount, "LKR", rate, DUE);
    }

    private BookingPaymentSnapshot snapshot(
            String bookingId,
            String customerId,
            BookingStatus status,
            String amount,
            String currency,
            String rate,
            Instant due) {

        return new BookingPaymentSnapshot(
                bookingId,
                "ref-" + bookingId,
                customerId,
                "provider-1",
                "listing-1",
                "category-1",
                status,
                money(amount),
                currency,
                money(rate),
                ACCEPTED.minusSeconds(3600),
                ACCEPTED,
                due);
    }

    private BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}
