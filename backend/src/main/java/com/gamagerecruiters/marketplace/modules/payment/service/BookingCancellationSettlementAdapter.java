package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.port.CancellationSettlementPort;

/**
 * Connects the WP05 paid cancellation workflow to WP07 settlement acceptance.
 *
 * Acceptance confirms durable settlement registration, not completion
 * of refund or penalty processing.
 */
@Component
public class BookingCancellationSettlementAdapter
        implements CancellationSettlementPort {

    private final BookingCancellationSettlementService settlementService;

    public BookingCancellationSettlementAdapter(
            BookingCancellationSettlementService settlementService) {

        this.settlementService = Objects.requireNonNull(
                settlementService, "Cancellation settlement service is required");
    }

    @Override
    public void settleBookingCancellation(
            String bookingId,
            BigDecimal refundAmount,
            BigDecimal penaltyAmount,
            String idempotencyKey) {

        settlementService.settleBookingCancellation(
                bookingId,
                refundAmount,
                penaltyAmount,
                idempotencyKey);
    }
}