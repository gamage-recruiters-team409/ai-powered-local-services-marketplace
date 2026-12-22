package com.gamagerecruiters.marketplace.modules.booking.dto;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Cancel a booking / withdraw a request: reason from the dropdown; {@code note} only for OTHER (C-09).
 * {@code paidTermsId}: for a paid booking, the {@code paid.termsId} of the cancellation preview the user confirmed;
 * the server recalculates the money terms and refuses the cancellation if they differ (it never uses client amounts).
 */
public record CancelBookingRequest(
        @NotNull(message = "reason is required")
        BookingCancelReason reason,

        @Size(max = 300, message = "note must be at most 300 characters")
        String note,

        @Size(max = 64, message = "paidTermsId must be at most 64 characters")
        String paidTermsId
) {

    /** Unpaid cancellations / withdrawals and recurring-series cancellations need no money terms. */
    public CancelBookingRequest(BookingCancelReason reason, String note) {
        this(reason, note, null);
    }
}
