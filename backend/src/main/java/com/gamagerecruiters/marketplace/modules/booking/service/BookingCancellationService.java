package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancellationPreviewResponse;

/** Cancel a booking or withdraw a request (UC-06, FR-BOOK-005, C-01, C-09). */
public interface BookingCancellationService {

    CancellationPreviewResponse preview(String bookingId);

    CancelBookingResponse cancel(String bookingId, CancelBookingRequest request);
}
