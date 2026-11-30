package com.gamagerecruiters.marketplace.modules.booking.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancellationPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingCancellationService;

import jakarta.validation.Valid;

/** Cancel a booking or withdraw a request (UC-06). Only the booking's customer or provider. */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/bookings/{bookingId}")
public class BookingCancellationController {

    private final BookingCancellationService cancellationService;

    public BookingCancellationController(BookingCancellationService cancellationService) {
        this.cancellationService = cancellationService;
    }

    /** Data for the cancel pop-up: can cancel?, reasons, 30-day cancellation count and thresholds. */
    @GetMapping("/cancellation")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<CancellationPreviewResponse> preview(@PathVariable String bookingId) {
        return ResponseEntity.ok(cancellationService.preview(bookingId));
    }

    /** Cancel / withdraw with a dropdown reason (C-09). */
    @PostMapping("/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<CancelBookingResponse> cancel(@PathVariable String bookingId,
                                                        @Valid @RequestBody CancelBookingRequest request) {
        return ResponseEntity.ok(cancellationService.cancel(bookingId, request));
    }
}
