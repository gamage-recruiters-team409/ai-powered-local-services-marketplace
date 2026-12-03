package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.domain.DisputePayoutHold;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;

class BookingEarningsEligibilityServiceTest {

    private static final String PROVIDER_ID = "provider-1";
    private static final String BOOKING_ID = "booking-1";
    private static final String PAYMENT_ID = "payment-1";
    private static final String CURRENCY = "LKR";

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    private static final Duration MATURITY = Duration.ofHours(72);

    private BookingFinancialSnapshotService snapshotService;
    private BookingFacade bookingFacade;
    private CompletionLookup completionLookup;
    private DisputePayoutHoldRepository holdRepository;
    private BookingPayoutAllocationCalculator allocationCalculator;

    private BookingCancellationEligibilityService cancellationEligibilityService;
    private BookingEarningsEligibilityService service;

    @BeforeEach
    void setUp() {
        snapshotService = mock(BookingFinancialSnapshotService.class);
        bookingFacade = mock(BookingFacade.class);
        completionLookup = mock(CompletionLookup.class);
        holdRepository = mock(DisputePayoutHoldRepository.class);
        allocationCalculator = mock(BookingPayoutAllocationCalculator.class);
        cancellationEligibilityService =
                mock(BookingCancellationEligibilityService.class);

        service = new BookingEarningsEligibilityService(
                snapshotService,
                bookingFacade,
                completionLookup,
                holdRepository,
                allocationCalculator,
                cancellationEligibilityService);

        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.CAPTURED, BigDecimal.ZERO));

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        PROVIDER_ID, BookingStatus.COMPLETED));

        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(
                        NOW.minus(Duration.ofHours(73))));

        when(holdRepository.findByBookingId(BOOKING_ID))
                .thenReturn(List.of());

        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(new BigDecimal("5000.00"));
    }

    @Test
    void returnsEligibleAvailableEarnings() {
        assertAmount("5000.00", calculate());

        verify(allocationCalculator).calculateAvailable(any());
    }

    @Test
    void allowsReleasedPayment() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.RELEASED, BigDecimal.ZERO));

        assertAmount("5000.00", calculate());
    }

    @Test
    void allowsExactMaturityBoundary() {
        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(NOW.minus(MATURITY)));

        assertAmount("5000.00", calculate());
    }

    @Test
    void excludesPaymentBeforeMaturityBoundary() {
        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(
                        NOW.minus(MATURITY).plusNanos(1)));

        assertAmount("0", calculate());

        verifyNoInteractions(allocationCalculator);
    }

    @Test
    void excludesPartiallyRefundedPayment() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.PARTIALLY_REFUNDED,
                        new BigDecimal("1000.00")));

        assertAmount("0", calculate());

        verifyNoInteractions(allocationCalculator);
    }

    @Test
    void excludesFullyRefundedPayment() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.REFUNDED,
                        new BigDecimal("6000.00")));

        assertAmount("0", calculate());
    }

    @Test
    void excludesRefundPendingPayment() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.REFUND_PENDING,
                        BigDecimal.ZERO));

        assertAmount("0", calculate());
    }

    @Test
    void excludesCapturedPaymentWithRefundedAmount() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.CAPTURED,
                        new BigDecimal("1000.00")));

        assertAmount("0", calculate());
    }

    @Test
    void excludesIncompleteBooking() {
        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        PROVIDER_ID, BookingStatus.CONFIRMED));

        assertAmount("0", calculate());

        verifyNoInteractions(allocationCalculator);
    }

    @Test
    void excludesBookingWithoutCompletionEvidence() {
        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.empty());

        assertAmount("0", calculate());
    }

    @Test
    void rejectsUnavailableCompletionLookup() {
        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsFutureCompletionEvidence() {
        when(completionLookup.findConfirmedAt(BOOKING_ID))
                .thenReturn(Optional.of(NOW.plusSeconds(1)));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void excludesPendingDisputeHold() {
        arrangeHold(DisputePayoutHold.HoldStatus.PENDING);

        assertAmount("0", calculate());

        verifyNoInteractions(allocationCalculator);
    }

    @Test
    void excludesAppliedDisputeHold() {
        arrangeHold(DisputePayoutHold.HoldStatus.APPLIED);

        assertAmount("0", calculate());

        verifyNoInteractions(allocationCalculator);
    }

    @Test
    void rejectsUnavailableDisputeHoldHistory() {
        when(holdRepository.findByBookingId(BOOKING_ID))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsInvalidDisputeHoldHistory() {
        when(holdRepository.findByBookingId(BOOKING_ID))
                .thenReturn(Arrays.asList((DisputePayoutHold) null));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingDisputeHoldStatus() {
        DisputePayoutHold hold = mock(DisputePayoutHold.class);

        when(holdRepository.findByBookingId(BOOKING_ID))
                .thenReturn(List.of(hold));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingFinancialSnapshot() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsFinancialSnapshotOwnershipMismatch() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(
                        new BookingFinancialSnapshotService.FinancialSnapshot(
                                PAYMENT_ID, BOOKING_ID,
                                "customer-1", "different-provider",
                                CURRENCY, PaymentStatus.CAPTURED,
                                new BigDecimal("6000.00"),
                                new BigDecimal("1000.00"),
                                new BigDecimal("5000.00"),
                                BigDecimal.ZERO));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingPaymentStatus() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(null, BigDecimal.ZERO));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingRefundedAmount() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(PaymentStatus.CAPTURED, null));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsNegativeRefundedAmount() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(
                        PaymentStatus.CAPTURED,
                        new BigDecimal("-1.00")));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingBookingParticipants() {
        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsBookingProviderMismatch() {
        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        "different-provider", BookingStatus.COMPLETED));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingBookingStatus() {
        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(PROVIDER_ID, null));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsLedgerProviderMismatch() {
        EarningsLedgerEntry entry = ledgerEntry();
        entry.setProviderId("different-provider");

        assertThrows(IllegalStateException.class,
                () -> calculate(List.of(entry)));
    }

    @Test
    void rejectsLedgerBookingMismatch() {
        EarningsLedgerEntry entry = ledgerEntry();
        entry.setBookingId("different-booking");

        assertThrows(IllegalStateException.class,
                () -> calculate(List.of(entry)));
    }

    @Test
    void rejectsLedgerPaymentMismatch() {
        EarningsLedgerEntry entry = ledgerEntry();
        entry.setPaymentId("different-payment");

        assertThrows(IllegalStateException.class,
                () -> calculate(List.of(entry)));
    }

    @Test
    void rejectsLedgerCurrencyMismatch() {
        EarningsLedgerEntry entry = ledgerEntry();
        entry.setCurrency("USD");

        assertThrows(IllegalStateException.class,
                () -> calculate(List.of(entry)));
    }

    @Test
    void rejectsNullLedgerEntry() {
        assertThrows(IllegalStateException.class,
                () -> calculate(Arrays.asList(
                        (EarningsLedgerEntry) null)));
    }

    @Test
    void returnsZeroForEmptyLedger() {
        assertAmount("0", calculate(List.of()));

        verifyNoInteractions(
                snapshotService,
                bookingFacade,
                completionLookup,
                holdRepository,
                allocationCalculator);
    }

    @Test
    void returnsZeroForNoAvailableEarnings() {
        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(BigDecimal.ZERO);

        assertAmount("0", calculate());
    }

    @Test
    void rejectsNegativeAvailableEarnings() {
        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(new BigDecimal("-1.00"));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsMissingAvailableEarnings() {
        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(null);

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void rejectsNegativeMaturityDuration() {
        assertThrows(IllegalArgumentException.class,
                () -> service.calculateEligibleAvailable(
                        PROVIDER_ID, CURRENCY,
                        BOOKING_ID, PAYMENT_ID,
                        List.of(ledgerEntry()), NOW,
                        Duration.ofHours(-1)));
    }

    @Test
    void rejectsBlankProviderId() {
        assertThrows(IllegalArgumentException.class,
                () -> service.calculateEligibleAvailable(
                        " ", CURRENCY,
                        BOOKING_ID, PAYMENT_ID,
                        List.of(ledgerEntry()), NOW, MATURITY));
    }

    @Test
    void rejectsNullLedgerHistory() {
        assertThrows(NullPointerException.class,
                () -> calculate(null));
    }

    @Test
    void allowsMaturedPartialRefundCancellation() {
        arrangeCancellation(
                PaymentStatus.PARTIALLY_REFUNDED,
                "3000.00", NOW, "2500.00");

        assertAmount("2500.00", calculate());
        verifyNoInteractions(completionLookup);
    }

    @Test
    void allowsMaturedZeroRefundCancellation() {
        arrangeCancellation(
                PaymentStatus.CAPTURED,
                "0.00", NOW, "5000.00");

        assertAmount("5000.00", calculate());
        verifyNoInteractions(completionLookup);
    }

    @Test
    void excludesCancellationBeforeMaturity() {
        arrangeCancellation(
                PaymentStatus.PARTIALLY_REFUNDED,
                "3000.00", NOW.plusNanos(1), "2500.00");

        assertAmount("0", calculate());
        verify(allocationCalculator, never()).calculateAvailable(any());
    }

    @Test
    void excludesCancellationWithoutCompletedSettlement() {
        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        PROVIDER_ID, BookingStatus.CANCELLED_BY_CUSTOMER));

        assertAmount("0", calculate());
        verify(allocationCalculator, never()).calculateAvailable(any());
    }

    @Test
    void excludesCancellationWithActiveDisputeHold() {
        arrangeCancellation(
                PaymentStatus.PARTIALLY_REFUNDED,
                "3000.00", NOW, "2500.00");

        arrangeHold(DisputePayoutHold.HoldStatus.APPLIED);

        assertAmount("0", calculate());
        verify(allocationCalculator, never()).calculateAvailable(any());
    }

    @Test
    void rejectsCancellationBalanceAboveProviderEntitlement() {
        arrangeCancellation(
                PaymentStatus.PARTIALLY_REFUNDED,
                "3000.00", NOW, "2500.00");

        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(new BigDecimal("2500.01"));

        assertThrows(IllegalStateException.class, this::calculate);
    }

    @Test
    void blocksEarningsAllocationDuringActiveFinancialReservation() {
        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(
                        new BookingFinancialSnapshotService.FinancialSnapshot(
                                PAYMENT_ID, BOOKING_ID,
                                "customer-1", PROVIDER_ID,
                                CURRENCY, PaymentStatus.CAPTURED,
                                new BigDecimal("6000.00"),
                                new BigDecimal("1000.00"),
                                new BigDecimal("5000.00"),
                                BigDecimal.ZERO,
                                true));

        assertAmount("0", calculate());

        verify(allocationCalculator, never())
                .calculateAvailable(any());

        verifyNoInteractions(cancellationEligibilityService);
    }

    private void arrangeCancellation(
            PaymentStatus status,
            String refundedAmount,
            Instant eligibleAt,
            String entitlement) {

        BigDecimal refunded = new BigDecimal(refundedAmount);
        BigDecimal providerEntitlement = new BigDecimal(entitlement);

        when(snapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(snapshot(status, refunded));

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(participants(
                        PROVIDER_ID, BookingStatus.CANCELLED_BY_CUSTOMER));

        when(cancellationEligibilityService.evaluate(
                BOOKING_ID,
                PAYMENT_ID,
                "customer-1",
                PROVIDER_ID,
                CURRENCY,
                status,
                new BigDecimal("6000.00"),
                new BigDecimal("1000.00"),
                refunded,
                NOW))
                .thenReturn(Optional.of(
                        new BookingCancellationEligibilityService
                                .CancellationEligibility(
                                        eligibleAt, providerEntitlement)));

        when(allocationCalculator.calculateAvailable(any()))
                .thenReturn(providerEntitlement);
    }

    private BigDecimal calculate() {
        return calculate(List.of(ledgerEntry()));
    }

    private BigDecimal calculate(List<EarningsLedgerEntry> entries) {
        return service.calculateEligibleAvailable(
                PROVIDER_ID, CURRENCY,
                BOOKING_ID, PAYMENT_ID,
                entries, NOW, MATURITY);
    }

    private void arrangeHold(DisputePayoutHold.HoldStatus status) {
        DisputePayoutHold hold = mock(DisputePayoutHold.class);

        when(hold.getStatus()).thenReturn(status);

        when(holdRepository.findByBookingId(BOOKING_ID))
                .thenReturn(List.of(hold));
    }

    private BookingFinancialSnapshotService.FinancialSnapshot snapshot(
            PaymentStatus status,
            BigDecimal refundedAmount) {

        return new BookingFinancialSnapshotService.FinancialSnapshot(
                PAYMENT_ID, BOOKING_ID,
                "customer-1", PROVIDER_ID,
                CURRENCY, status,
                new BigDecimal("6000.00"),
                new BigDecimal("1000.00"),
                new BigDecimal("5000.00"),
                refundedAmount);
    }

    private BookingParticipants participants(
            String providerId,
            BookingStatus status) {

        return new BookingParticipants(
                BOOKING_ID, null, "listing-1",
                "customer-1", providerId, status,
                NOW.minus(Duration.ofDays(10)),
                NOW.minus(Duration.ofDays(9)));
    }

    private EarningsLedgerEntry ledgerEntry() {
        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey("earning-pending:" + PAYMENT_ID);
        entry.setBookingId(BOOKING_ID);
        entry.setPaymentId(PAYMENT_ID);
        entry.setProviderId(PROVIDER_ID);
        entry.setCurrency(CURRENCY);
        entry.setEventType(EarningsLedgerEventType.EARNING_PENDING);
        entry.setAmount(new BigDecimal("5000.00"));
        entry.setSequenceNumber(1L);
        entry.setCreatedAt(NOW.minus(Duration.ofDays(5)));

        return entry;
    }

    private void assertAmount(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}