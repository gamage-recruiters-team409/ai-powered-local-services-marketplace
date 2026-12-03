package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.modules.booking.dto.AvailableSlotsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.RescheduleBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.RescheduleResponse;

/**
 * Reschedule (FR-BOOK-007): either party of a CONFIRMED booking proposes a new time; the other approves or
 * rejects; the requester can withdraw. Rules come from {@link ReschedulePolicy}.
 */
public interface BookingRescheduleService {

    /** Free slots for this booking's provider and length on a date, ignoring the booking's own current time. */
    AvailableSlotsResponse availableSlots(String bookingId, String date);

    RescheduleResponse request(String bookingId, RescheduleBookingRequest request);

    /*
     * Approve / reject / withdraw act only on the request the user saw: {@code requestId} must be the id of the
     * pending request, otherwise 409 RESCHEDULE_REQUEST_CHANGED (a replacement request is never touched).
     */

    RescheduleResponse approve(String bookingId, String requestId);

    RescheduleResponse reject(String bookingId, String requestId);

    RescheduleResponse withdraw(String bookingId, String requestId);
}
