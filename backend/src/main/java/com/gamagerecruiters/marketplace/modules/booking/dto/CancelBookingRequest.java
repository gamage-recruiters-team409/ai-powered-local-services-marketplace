package com.gamagerecruiters.marketplace.modules.booking.dto;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Cancel a booking / withdraw a request: reason from the dropdown; {@code note} only for OTHER (C-09). */
public record CancelBookingRequest(
        @NotNull(message = "reason is required")
        BookingCancelReason reason,

        @Size(max = 300, message = "note must be at most 300 characters")
        String note
) {
}
