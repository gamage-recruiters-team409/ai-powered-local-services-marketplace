package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BookingCancellationSettlementAdapterTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String KEY = "cancel-booking-001";

    private static final BigDecimal FULL_REFUND = new BigDecimal("10000.00");

    private static final BigDecimal PARTIAL_REFUND = new BigDecimal("5000.00");

    private static final BigDecimal PENALTY = new BigDecimal("3000.00");

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private BookingCancellationSettlementService settlementService;

    private BookingCancellationSettlementAdapter adapter;

    @BeforeEach
    void setUp() {

        settlementService = mock(BookingCancellationSettlementService.class);

        adapter = new BookingCancellationSettlementAdapter(
                settlementService);
    }

    @Test
    void delegatesFullCustomerRefundWithoutPenalty() {

        adapter.settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, ZERO, KEY);

        verify(settlementService).settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, ZERO, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void delegatesPartialCustomerRefundWithoutPenalty() {

        adapter.settleBookingCancellation(
                BOOKING_ID, PARTIAL_REFUND, ZERO, KEY);

        verify(settlementService).settleBookingCancellation(
                BOOKING_ID, PARTIAL_REFUND, ZERO, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void delegatesZeroRefundCancellation() {

        adapter.settleBookingCancellation(
                BOOKING_ID, ZERO, ZERO, KEY);

        verify(settlementService).settleBookingCancellation(
                BOOKING_ID, ZERO, ZERO, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void delegatesProviderCancellationWithPenalty() {

        adapter.settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        verify(settlementService).settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void preservesOriginalIdempotencyKeyOnRepeatedCalls() {

        adapter.settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        adapter.settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        verify(settlementService, times(2))
                .settleBookingCancellation(
                        BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void propagatesSettlementFailureToBookingModule() {

        IllegalStateException failure = new IllegalStateException(
                "Settlement temporarily unavailable");

        when(settlementService.settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY))
                .thenThrow(failure);

        IllegalStateException result = assertThrows(
                IllegalStateException.class,
                () -> adapter.settleBookingCancellation(
                        BOOKING_ID, FULL_REFUND, PENALTY, KEY));

        assertSame(failure, result);

        verify(settlementService).settleBookingCancellation(
                BOOKING_ID, FULL_REFUND, PENALTY, KEY);

        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void rejectsMissingSettlementService() {

        assertThrows(
                NullPointerException.class,
                () -> new BookingCancellationSettlementAdapter(null));
    }
}